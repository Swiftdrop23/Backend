package swiftdrop.backend.deliveryrequest.api;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import swiftdrop.backend.parcel.ParcelService;

/** Minimal current-state read for Member 2; independent of shared legacy parcel JSON/routes. */
@RestController
@Profile("!worker")
@RequestMapping("/api/v1/customer/deliveries")
public final class CustomerDeliveryQueryController {
    private final DeliveryAccess access;
    private final ParcelService parcels;

    public CustomerDeliveryQueryController(DeliveryAccess access, ParcelService parcels) {
        this.access = access;
        this.parcels = parcels;
    }

    public record CurrentDelivery(String trackingNumber, String status) {}

    @GetMapping("/track/{trackingNumber}")
    public CurrentDelivery track(@PathVariable String trackingNumber) {
        var customer = access.customer();
        access.requirePersistence();
        var parcel = parcels.trackForCustomer(customer.customerId(), trackingNumber)
                .orElseThrow(() -> new DeliveryApiException(404, "DELIVERY_NOT_FOUND", "Delivery not found."));
        return new CurrentDelivery(parcel.getTrackingNumber(), parcel.getStatus().name());
    }
}
