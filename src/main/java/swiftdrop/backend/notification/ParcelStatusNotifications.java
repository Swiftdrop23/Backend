package swiftdrop.backend.notification;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class ParcelStatusNotifications {
    private final CustomerNotificationWriter customers;
    private final WebhookService webhooks;

    public ParcelStatusNotifications(CustomerNotificationWriter customers, WebhookService webhooks) {
        this.customers = customers;
        this.webhooks = webhooks;
    }

    // Invoke once after a verified status transition, inside its transaction.
    // Both account IDs must come from stored parcel ownership. Either can be absent.
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID eventId, String trackingNumber, String status, String customerId, String merchantId) {
        Objects.requireNonNull(eventId);
        if (customerId != null) customers.recordStatus(customerId, trackingNumber, status);
        if (merchantId != null) webhooks.queueParcelStatus(eventId, merchantId, trackingNumber, status);
    }
}
