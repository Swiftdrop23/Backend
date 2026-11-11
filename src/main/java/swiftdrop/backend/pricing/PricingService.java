package swiftdrop.backend.pricing;

/** Internal pricing boundary; authentication belongs to the future calling application layer. */
public interface PricingService {

    /**
     * Requests a quote for validated delivery inputs.
     *
     * @throws IllegalArgumentException if the request is null
     */
    QuoteResult quote(QuoteRequest request);
}
