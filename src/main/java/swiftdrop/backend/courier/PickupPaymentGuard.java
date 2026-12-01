package swiftdrop.backend.courier;

import java.util.Optional;

/** Stops a pickup while the delivery fee for the parcel is still unpaid (implemented by the payment module). */
public interface PickupPaymentGuard {

    /** Empty when the parcel may be picked up; otherwise the message to show the courier. */
    Optional<String> blockPickup(long parcelId);

    PickupPaymentGuard NONE = parcelId -> Optional.empty();
}
