package swiftdrop.backend.courier;

import java.util.Optional;

/**
 * Stops a pickup while the delivery fee is still unpaid, and a delivery while its cash on delivery is not yet
 * collected (implemented by the payment module).
 */
public interface PickupPaymentGuard {

    /** Empty when the parcel may be picked up; otherwise the message to show the courier. */
    Optional<String> blockPickup(long parcelId);

    /** Empty when the parcel may be marked delivered; otherwise the message to show the courier. */
    default Optional<String> blockDelivery(long parcelId) {
        return Optional.empty();
    }

    PickupPaymentGuard NONE = parcelId -> Optional.empty();
}
