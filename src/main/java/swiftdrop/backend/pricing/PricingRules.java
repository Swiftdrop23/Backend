package swiftdrop.backend.pricing;

import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;

/** Immutable rule snapshot. Currency, scale, and rounding have no production defaults. */
public record PricingRules(Currency currency, int amountScale, RoundingMode roundingMode,
                           List<ZoneWeightRule> rules) {

    public PricingRules {
        if (currency == null || roundingMode == null || amountScale < 0) {
            throw new IllegalArgumentException("Currency, nonnegative amount scale, and rounding mode are required");
        }
        if (rules == null || rules.stream().anyMatch(rule -> rule == null)) {
            throw new IllegalArgumentException("Rule list and its entries must be present");
        }
        rules = List.copyOf(rules);
        for (int i = 0; i < rules.size(); i++) {
            ZoneWeightRule first = rules.get(i);
            for (int j = i + 1; j < rules.size(); j++) {
                ZoneWeightRule second = rules.get(j);
                if (first.pickupZone().equals(second.pickupZone())
                        && first.dropOffZone().equals(second.dropOffZone())
                        && first.minimumWeightInclusive().compareTo(second.maximumWeightExclusive()) < 0
                        && second.minimumWeightInclusive().compareTo(first.maximumWeightExclusive()) < 0) {
                    throw new IllegalArgumentException("Overlapping weight bands for the same zone pair");
                }
            }
        }
    }
}
