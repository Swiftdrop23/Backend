package swiftdrop.backend.pricing;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;
import java.util.Optional;

/**
 * A pricing outcome, not a persisted or confirmed delivery quote.
 * Monetary amounts use BigDecimal. Currency and rounding policy are supplied by the
 * rule provider; production values still require team agreement.
 */
public sealed interface QuoteResult permits QuoteResult.PricingUnavailable,
        QuoteResult.Priced, QuoteResult.Unsupported {

    Optional<BigDecimal> amount();

    record Priced(BigDecimal quotedAmount, Currency currency) implements QuoteResult {

        public Priced {
            if (quotedAmount == null || quotedAmount.signum() < 0 || currency == null) {
                throw new IllegalArgumentException("A nonnegative amount and currency are required");
            }
        }

        @Override
        public Optional<BigDecimal> amount() {
            return Optional.of(quotedAmount);
        }
    }

    enum UnsupportedReason {
        ZONE_PAIR,
        WEIGHT
    }

    record Unsupported(UnsupportedReason reason) implements QuoteResult {

        public Unsupported {
            Objects.requireNonNull(reason, "Unsupported reason is required");
        }

        @Override
        public Optional<BigDecimal> amount() {
            return Optional.empty();
        }
    }

    /** No amount is available; this must not be interpreted as a free delivery. */
    record PricingUnavailable() implements QuoteResult {

        @Override
        public Optional<BigDecimal> amount() {
            return Optional.empty();
        }
    }
}
