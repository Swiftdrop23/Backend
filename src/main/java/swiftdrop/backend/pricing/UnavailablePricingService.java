package swiftdrop.backend.pricing;

/**
 * Placeholder until approved zones and weight-based pricing rules are supplied.
 * Deliberately has no Spring wiring, persistence, or external service dependencies.
 */
public final class UnavailablePricingService implements PricingService {

    @Override
    public QuoteResult quote(QuoteRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Quote request is required");
        }
        return new QuoteResult.PricingUnavailable();
    }
}
