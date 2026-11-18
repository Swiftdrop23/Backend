package swiftdrop.backend.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import swiftdrop.backend.parcel.ParcelStatus;

@Component
public class CustomerNotificationWriter {
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final boolean enabled;

    public CustomerNotificationWriter(JdbcTemplate jdbc, ApplicationEventPublisher events,
                                      @Value("${swiftdrop.notifications.capture-enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.events = events;
        this.enabled = enabled;
    }

    // Call from a server-owned parcel workflow, in the same transaction as the parcel change.
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String customerId, String trackingNumber, ParcelStatus status) {
        recordStatus(customerId, trackingNumber, status.name());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStatus(String customerId, String trackingNumber, String status) {
        if (!enabled) return;
        Long id = jdbc.queryForObject("""
                INSERT INTO customer_notifications (customer_id, tracking_number, status)
                VALUES (?, ?, ?)
                RETURNING id
                """, Long.class, customerId, trackingNumber, status);
        if (id != null) events.publishEvent(new ParcelNotificationEvent(id, customerId, trackingNumber, status));
    }
}
