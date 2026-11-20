package swiftdrop.backend.courier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import swiftdrop.backend.notification.ParcelStatusNotifications;
import swiftdrop.backend.tracking.StatusHistoryService;

import java.util.List;
import java.util.UUID;

/**
 * Connects the courier module (Member 7) to the shared parcel status, tracking history (Member 3)
 * and customer notifications (Member 9).
 *
 * <p>CourierService publishes {@link CourierModels.StatusChanged} inside its transaction. This
 * listener runs in that same transaction, so the courier outcome, parcels.status, status_history
 * and the customer notification are saved together or not at all.
 */
@Component
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierParcelStatusBridge {

    private final JdbcTemplate jdbc;
    private final ObjectProvider<StatusHistoryService> history;
    private final ObjectProvider<ParcelStatusNotifications> notifications;

    public CourierParcelStatusBridge(JdbcTemplate jdbc, ObjectProvider<StatusHistoryService> history,
                                     ObjectProvider<ParcelStatusNotifications> notifications) {
        this.jdbc = jdbc;
        this.history = history;
        this.notifications = notifications;
    }

    @EventListener
    public void onCourierStatusChanged(CourierModels.StatusChanged event) {
        String next = parcelStatusFor(event.status());
        if (next == null) {
            return;
        }
        List<String> current = jdbc.queryForList("SELECT status FROM parcels WHERE id = ? FOR UPDATE", String.class, event.parcelId());
        if (current.isEmpty() || next.equals(current.getFirst())) {
            return;
        }
        String previous = current.getFirst();
        jdbc.update("UPDATE parcels SET status = ? WHERE id = ?", next, event.parcelId());

        StatusHistoryService statusHistory = history.getIfAvailable();
        if (statusHistory != null) {
            statusHistory.record(event.parcelId(), event.trackingNumber(), previous, next, "courier " + event.courierSubject(), null);
        }

        ParcelStatusNotifications customerNotifications = notifications.getIfAvailable();
        if (customerNotifications != null) {
            String customerId = jdbc.queryForList("""
                    SELECT q.customer_id FROM parcel_confirmations c
                    JOIN delivery_quotes q ON q.id::text = c.quote_id::text
                    WHERE c.parcel_id = ?
                    """, String.class, event.parcelId()).stream().findFirst().orElse(null);
            if (customerId != null) {
                customerNotifications.record(UUID.randomUUID(), event.trackingNumber(), next, customerId, null);
            }
        }
    }

    /** Courier statuses map one to one onto parcel statuses; PENDING (not yet picked up) changes nothing. */
    static String parcelStatusFor(CourierStatus status) {
        if (status == null || status == CourierStatus.PENDING) {
            return null;
        }
        return status.name();
    }
}
