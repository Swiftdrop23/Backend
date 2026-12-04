package swiftdrop.backend.deliveryrequest.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import swiftdrop.backend.deliveryrequest.*;
import swiftdrop.backend.notification.CustomerNotificationWriter;
import swiftdrop.backend.parcel.ParcelStatus;

/** Owner-scoped parcel row lock serializes cancellation with pickup and repeated cancellation. */
public final class JdbcDeliveryCancellationStore implements DeliveryCancellationStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CustomerNotificationWriter notifications;

    public JdbcDeliveryCancellationStore(JdbcTemplate jdbc, TransactionTemplate transaction,
                                         CustomerNotificationWriter notifications) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.notifications = notifications;
    }

    @Override
    public DeliveryCancellationResult cancelOwned(CustomerIdentityProvider.Authenticated customer, String trackingNumber) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Cancellation must be invoked outside an existing transaction");
        }
        return transaction.execute(tx -> {
            var rows = jdbc.query("""
                SELECT p.id,p.status FROM parcels p
                JOIN parcel_confirmations c ON c.parcel_id=p.id
                JOIN delivery_quotes q ON q.id=c.quote_id
                WHERE q.customer_id=? AND p.tracking_number=? FOR UPDATE OF p
                """, (rs, row) -> new Current(rs.getLong("id"), ParcelStatus.valueOf(rs.getString("status"))),
                    customer.customerId(), trackingNumber);
            if (rows.isEmpty()) return new DeliveryCancellationResult.NotFound();
            Current current = rows.getFirst();
            if (current.status() == ParcelStatus.CANCELLED) return new DeliveryCancellationResult.Cancelled(trackingNumber);
            // Provisional: CREATED and PENDING are the only pre-pickup states. Never infer from enum order.
            if (current.status() != ParcelStatus.CREATED && current.status() != ParcelStatus.PENDING) {
                return new DeliveryCancellationResult.NotCancellable(current.status());
            }
            int changed = jdbc.update("UPDATE parcels SET status='CANCELLED' WHERE id=? AND status IN ('CREATED','PENDING')", current.id());
            if (changed != 1) throw new IllegalStateException("Locked delivery state changed unexpectedly");
            notifications.record(customer.customerId(), trackingNumber, ParcelStatus.CANCELLED);
            return new DeliveryCancellationResult.Cancelled(trackingNumber);
        });
    }

    private record Current(long id, ParcelStatus status) {}
}
