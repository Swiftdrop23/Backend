package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.QuoteResult;

import java.util.List;
import java.util.Objects;

/** A transient estimate outcome; it neither confirms nor saves a delivery. */
public sealed interface DeliveryQuoteResult permits DeliveryQuoteResult.Invalid,
        DeliveryQuoteResult.Unavailable, DeliveryQuoteResult.Unsupported, DeliveryQuoteResult.Quoted {

    record Invalid(List<DeliveryValidationError> errors) implements DeliveryQuoteResult {

        public Invalid {
            errors = List.copyOf(errors);
            if (errors.isEmpty()) {
                throw new IllegalArgumentException("An invalid request must include validation errors");
            }
        }
    }

    enum UnavailableReason {
        ZONE_CONFIGURATION,
        PRICING_CONFIGURATION
    }

    record Unavailable(UnavailableReason reason) implements DeliveryQuoteResult {

        public Unavailable {
            Objects.requireNonNull(reason, "Unavailable reason is required");
        }
    }

    enum UnsupportedReason {
        PICKUP_LOCATION,
        DROP_OFF_LOCATION,
        ZONE_PAIR,
        WEIGHT
    }

    record Unsupported(UnsupportedReason reason) implements DeliveryQuoteResult {

        public Unsupported {
            Objects.requireNonNull(reason, "Unsupported reason is required");
        }
    }

    record Quoted(QuoteResult.Priced price) implements DeliveryQuoteResult {

        public Quoted {
            Objects.requireNonNull(price, "Quoted price is required");
        }
    }
}
