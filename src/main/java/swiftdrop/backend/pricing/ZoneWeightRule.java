package swiftdrop.backend.pricing;

import java.math.BigDecimal;

/**
 * Provisional formula: baseAmount + amountPerWeightUnit * full parcel weight.
 * Provisional band: [minimumWeightInclusive, maximumWeightExclusive).
 * No production rates, units, maximums, or zone mappings are defined here.
 */
public record ZoneWeightRule(String pickupZone, String dropOffZone,
                            BigDecimal minimumWeightInclusive, BigDecimal maximumWeightExclusive,
                            BigDecimal baseAmount, BigDecimal amountPerWeightUnit) {

    public ZoneWeightRule {
        if (pickupZone == null || pickupZone.isBlank() || dropOffZone == null || dropOffZone.isBlank()) {
            throw new IllegalArgumentException("Rule pickup and drop-off zones are required");
        }
        if (minimumWeightInclusive == null || minimumWeightInclusive.signum() < 0
                || maximumWeightExclusive == null
                || maximumWeightExclusive.compareTo(minimumWeightInclusive) <= 0) {
            throw new IllegalArgumentException("Rule weight range must have 0 <= minimum < maximum");
        }
        if (baseAmount == null || baseAmount.signum() < 0
                || amountPerWeightUnit == null || amountPerWeightUnit.signum() < 0) {
            throw new IllegalArgumentException("Rule amounts must be present and nonnegative");
        }
    }

    boolean matchesZones(ZoneQuoteRequest request) {
        return pickupZone.equals(request.pickupZone()) && dropOffZone.equals(request.dropOffZone());
    }

    boolean containsWeight(BigDecimal weight) {
        return weight.compareTo(minimumWeightInclusive) >= 0 && weight.compareTo(maximumWeightExclusive) < 0;
    }
}
