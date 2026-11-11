package swiftdrop.backend.pricing;

import java.math.BigDecimal;

/** Resolved zone identifiers, not addresses. Weight uses the supplied rules' agreed unit. */
public record ZoneQuoteRequest(String pickupZone, String dropOffZone, BigDecimal parcelWeight) {

    public ZoneQuoteRequest {
        if (pickupZone == null || pickupZone.isBlank() || dropOffZone == null || dropOffZone.isBlank()) {
            throw new IllegalArgumentException("Pickup and drop-off zones are required");
        }
        if (parcelWeight == null || parcelWeight.signum() <= 0) {
            throw new IllegalArgumentException("Parcel weight is required and must be positive");
        }
    }
}
