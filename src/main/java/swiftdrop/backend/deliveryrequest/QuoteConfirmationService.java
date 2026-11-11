package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.QuoteResult;

import java.util.List;
import java.util.Objects;

/** Internal price-revalidation decision; intentionally has no parcel or event dependencies. */
public final class QuoteConfirmationService {

    private final IssuedQuoteLookup issuedQuoteLookup;
    private final DeliveryQuoteCalculator quoteService;

    public QuoteConfirmationService(IssuedQuoteLookup issuedQuoteLookup, DeliveryQuoteCalculator quoteService) {
        this.issuedQuoteLookup = Objects.requireNonNull(issuedQuoteLookup, "Issued quote lookup is required");
        this.quoteService = Objects.requireNonNull(quoteService, "Delivery quote service is required");
    }

    /** Accept only a reference, never a client-supplied price or replacement delivery details. */
    public QuoteConfirmationResult evaluate(CustomerIdentityProvider.Authenticated customer, String quoteId) {
        Objects.requireNonNull(customer, "Authenticated customer context is required");
        if (quoteId == null || quoteId.isBlank()) {
            return new QuoteConfirmationResult.Invalid(new DeliveryQuoteResult.Invalid(List.of(
                    new DeliveryValidationError("quoteId", DeliveryValidationError.Code.REQUIRED,
                            "Issued quote reference is required"))));
        }

        IssuedQuoteLookupResult lookup = Objects.requireNonNull(issuedQuoteLookup.findForConfirmation(customer, quoteId),
                "Issued quote lookup must return an explicit outcome");
        return switch (lookup) {
            case IssuedQuoteLookupResult.NotFound ignored -> new QuoteConfirmationResult.QuoteNotFound();
            case IssuedQuoteLookupResult.Unavailable ignored -> new QuoteConfirmationResult.Unavailable(
                    QuoteConfirmationResult.UnavailableReason.ISSUED_QUOTE_LOOKUP);
            case IssuedQuoteLookupResult.Found found -> evaluateSnapshot(customer, quoteId, found.quote());
        };
    }

    /** Reuse the authoritative snapshot supplied inside the store's transaction, without another lookup. */
    QuoteConfirmationResult evaluateSnapshot(CustomerIdentityProvider.Authenticated customer, String quoteId,
                                              IssuedQuoteSnapshot issued) {
        Objects.requireNonNull(customer, "Authenticated customer context is required");
        Objects.requireNonNull(issued, "Issued snapshot is required");
        if (!issued.belongsTo(customer, quoteId)) {
            return new QuoteConfirmationResult.QuoteNotFound();
        }
        DeliveryQuoteResult current = quoteService.quote(issued.details());
        return switch (current) {
            case DeliveryQuoteResult.Invalid invalid -> new QuoteConfirmationResult.Invalid(invalid);
            case DeliveryQuoteResult.Unavailable unavailable -> new QuoteConfirmationResult.Unavailable(
                    switch (unavailable.reason()) {
                        case ZONE_CONFIGURATION -> QuoteConfirmationResult.UnavailableReason.ZONE_CONFIGURATION;
                        case PRICING_CONFIGURATION -> QuoteConfirmationResult.UnavailableReason.PRICING_CONFIGURATION;
                    });
            case DeliveryQuoteResult.Unsupported unsupported -> new QuoteConfirmationResult.Unsupported(
                    unsupported.reason());
            case DeliveryQuoteResult.Quoted quoted -> compare(issued, quoted);
        };
    }

    private QuoteConfirmationResult compare(IssuedQuoteSnapshot issued,
                                            DeliveryQuoteResult.Quoted current) {
        QuoteResult.Priced previous = issued.presentedPrice();
        QuoteResult.Priced revised = current.price();
        if (previous.quotedAmount().compareTo(revised.quotedAmount()) != 0
                || !previous.currency().equals(revised.currency())) {
            return new QuoteConfirmationResult.PriceChanged(current);
        }
        return new QuoteConfirmationResult.MayProceed(issued.details(), current);
    }
}
