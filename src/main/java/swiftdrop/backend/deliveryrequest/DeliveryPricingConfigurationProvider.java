package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.PricingRules;
import java.util.Objects;
import java.util.Optional;

/** Supplies one immutable, historically identifiable location and pricing snapshot per calculation. */
@FunctionalInterface
public interface DeliveryPricingConfigurationProvider {
    Optional<Snapshot> current();

    record Snapshot(String revision, LocationZoneResolver resolver, PricingRules rules) {
        public Snapshot {
            if (revision == null || revision.isBlank()) {
                throw new IllegalArgumentException("Configuration revision is required");
            }
            Objects.requireNonNull(resolver);
            Objects.requireNonNull(rules);
        }
    }
}
