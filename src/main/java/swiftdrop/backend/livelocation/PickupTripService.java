package swiftdrop.backend.livelocation;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.notification.CustomerNotificationWriter;

/**
 * Pickup trips: the courier presses "Start pickup", the customer is notified and can then track the
 * courier live until the parcel is picked up.
 */
@Service
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class PickupTripService {

    /** Notification status shown to the customer as "Courier on the way". */
    public static final String ON_THE_WAY = "COURIER_ON_THE_WAY";

    private final LiveLocationStore store;
    private final ObjectProvider<CustomerNotificationWriter> notifications;

    public PickupTripService(LiveLocationStore store, ObjectProvider<CustomerNotificationWriter> notifications) {
        this.store = store;
        this.notifications = notifications;
    }

    @Transactional
    public LiveLocationStore.CourierStop start(long courierId, long deliveryId) {
        LiveLocationStore.CourierStop stop = store.stop(courierId, deliveryId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery not found."));
        if (!"PENDING".equals(stop.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This parcel has already been picked up.");
        }
        boolean started = store.startTrip(courierId, deliveryId);
        CustomerNotificationWriter writer = notifications.getIfAvailable();
        if (started && writer != null && stop.customerId() != null) {
            writer.recordStatus(stop.customerId(), stop.trackingNumber(), ON_THE_WAY);
        }
        return store.stop(courierId, deliveryId).orElse(stop);
    }

    @Transactional
    public void end(long courierId, long deliveryId) {
        store.endTrip(courierId, deliveryId);
    }
}
