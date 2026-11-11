package swiftdrop.backend.deliveryrequest;

import java.math.BigDecimal;

/**
 * Unvalidated application input, independent of HTTP or persistence.
 * Follows the sibling frontend form and draft quote payload: weight in kg, dimensions in cm.
 * These units and the input contract remain provisional pending team agreement.
 */
public record DeliveryQuoteRequest(String pickupAddress, String dropoffAddress, ParcelDetails parcel) {

    public record ParcelDetails(BigDecimal weightKg, DimensionsCm dimensionsCm) {}

    public record DimensionsCm(BigDecimal length, BigDecimal width, BigDecimal height) {}
}
