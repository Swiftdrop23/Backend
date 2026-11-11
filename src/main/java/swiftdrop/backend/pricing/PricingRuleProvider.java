package swiftdrop.backend.pricing;

import java.util.Optional;

/** Member 8 integration point: supply one validated, internally consistent snapshot per call. */
@FunctionalInterface
public interface PricingRuleProvider {

    /** Empty means pricing is unavailable; a present snapshot defines supported zone/weight bands. */
    Optional<PricingRules> currentRules();
}
