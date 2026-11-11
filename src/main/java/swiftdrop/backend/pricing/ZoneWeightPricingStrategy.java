package swiftdrop.backend.pricing;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/** Pure calculation core; no API, Spring wiring, location mapping, or persistence. */
public final class ZoneWeightPricingStrategy implements PricingStrategy {

    private final PricingRuleProvider ruleProvider;

    /** No provider configured: preserve explicit pricing-unavailable behavior. */
    public ZoneWeightPricingStrategy() {
        this(Optional::empty);
    }

    public ZoneWeightPricingStrategy(PricingRuleProvider ruleProvider) {
        this.ruleProvider = Objects.requireNonNull(ruleProvider, "Pricing rule provider is required");
    }

    @Override
    public QuoteResult quote(ZoneQuoteRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Zone quote request is required");
        }
        Optional<PricingRules> availableRules = Objects.requireNonNull(
                ruleProvider.currentRules(), "Provider must return an Optional rule snapshot");
        if (availableRules.isEmpty()) {
            return new QuoteResult.PricingUnavailable();
        }

        PricingRules snapshot = availableRules.get();
        boolean supportedZones = false;
        for (ZoneWeightRule rule : snapshot.rules()) {
            if (rule.matchesZones(request)) {
                supportedZones = true;
                if (rule.containsWeight(request.parcelWeight())) {
                    BigDecimal amount = rule.baseAmount()
                            .add(rule.amountPerWeightUnit().multiply(request.parcelWeight()))
                            .setScale(snapshot.amountScale(), snapshot.roundingMode());
                    return new QuoteResult.Priced(amount, snapshot.currency());
                }
            }
        }
        return new QuoteResult.Unsupported(supportedZones
                ? QuoteResult.UnsupportedReason.WEIGHT : QuoteResult.UnsupportedReason.ZONE_PAIR);
    }
}
