package swiftdrop.backend.deliveryrequest;

import java.util.Objects;

/** Decision only. None of these outcomes writes, consumes, or creates anything. */
public sealed interface QuoteConfirmationResult permits QuoteConfirmationResult.Invalid,
        QuoteConfirmationResult.QuoteNotFound, QuoteConfirmationResult.Unavailable,
        QuoteConfirmationResult.Unsupported, QuoteConfirmationResult.PriceChanged,
        QuoteConfirmationResult.MayProceed, QuoteConfirmationResult.Expired {

    record Expired() implements QuoteConfirmationResult {}

    record Invalid(DeliveryQuoteResult.Invalid validation) implements QuoteConfirmationResult {
        public Invalid {
            Objects.requireNonNull(validation, "Validation errors are required");
        }
    }

    record QuoteNotFound() implements QuoteConfirmationResult {}

    enum UnavailableReason {
        ISSUED_QUOTE_LOOKUP,
        ZONE_CONFIGURATION,
        PRICING_CONFIGURATION
    }

    record Unavailable(UnavailableReason reason) implements QuoteConfirmationResult {
        public Unavailable {
            Objects.requireNonNull(reason, "Unavailable reason is required");
        }
    }

    record Unsupported(DeliveryQuoteResult.UnsupportedReason reason) implements QuoteConfirmationResult {
        public Unsupported {
            Objects.requireNonNull(reason, "Unsupported reason is required");
        }
    }

    /** Revised transient quote for renewed review; it has not been issued or persisted. */
    record PriceChanged(DeliveryQuoteResult.Quoted revisedQuote) implements QuoteConfirmationResult {
        public PriceChanged {
            Objects.requireNonNull(revisedQuote, "Revised quote is required");
        }
    }

    /** Pricing eligibility only, not authorization, an idempotency result, or a creation guarantee. */
    record MayProceed(DeliveryQuoteRequest details, DeliveryQuoteResult.Quoted currentQuote)
            implements QuoteConfirmationResult {
        public MayProceed {
            Objects.requireNonNull(details, "Validated server-issued details are required");
            Objects.requireNonNull(currentQuote, "Current quote is required");
        }
    }
}
