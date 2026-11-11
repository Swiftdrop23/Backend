package swiftdrop.backend.pricing;

/** Calculation boundary after an application layer has resolved locations to zones. */
public interface PricingStrategy {

    QuoteResult quote(ZoneQuoteRequest request);
}
