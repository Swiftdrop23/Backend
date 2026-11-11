package swiftdrop.backend.pricing;

import java.math.BigDecimal;

/**
 * Inputs for pricing, without assuming zone mappings or a weight unit.
 * The weight unit must be agreed before integrating a real pricing provider.
 */
public record QuoteRequest(String pickupLocation, String dropOffLocation, BigDecimal parcelWeight) {

    public QuoteRequest {
        if (pickupLocation == null || pickupLocation.isBlank()) {
            throw new IllegalArgumentException("Pickup location is required");
        }
        if (dropOffLocation == null || dropOffLocation.isBlank()) {
            throw new IllegalArgumentException("Drop-off location is required");
        }
        if (parcelWeight == null || parcelWeight.signum() <= 0) {
            throw new IllegalArgumentException("Parcel weight is required and must be positive");
        }
    }
}
