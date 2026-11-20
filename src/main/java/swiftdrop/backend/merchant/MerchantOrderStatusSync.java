package swiftdrop.backend.merchant;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import swiftdrop.backend.notification.ParcelStatusNotifications;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import java.util.List;

/**
 * Member 10: when a merchant order's parcel changes status (dispatcher, courier), the merchant order follows it and
 * the merchant's webhook gets the update. Runs inside the same transaction as the status change.
 */
@Component
public class MerchantOrderStatusSync {
    private final JdbcTemplate jdbc;
    private final ParcelStatusNotifications notifications;

    public MerchantOrderStatusSync(JdbcTemplate jdbc, ParcelStatusNotifications notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    @EventListener
    public void onStatusChanged(ParcelStatusChanged event) {
        // CREATED is the order being placed; the merchant already has it as PENDING from the API response.
        if (event.parcelId() == null || event.newStatus() == null || "CREATED".equals(event.newStatus())) return;
        List<Long> merchantIds = jdbc.queryForList(
                "UPDATE merchant_orders SET status = ? WHERE parcel_id = ? RETURNING merchant_id",
                Long.class, event.newStatus(), event.parcelId());
        for (Long merchantId : merchantIds) {
            notifications.record(event.eventId(), event.trackingNo(), event.newStatus(), null, String.valueOf(merchantId));
        }
    }
}
