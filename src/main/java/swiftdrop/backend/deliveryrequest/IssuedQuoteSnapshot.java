package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.QuoteResult;

import java.util.Objects;

/** Authoritative immutable server snapshot, never assembled from a confirmation request body. */
public record IssuedQuoteSnapshot(String quoteId, String ownerCustomerId, DeliveryQuoteRequest details,
                                  QuoteResult.Priced presentedPrice) {
    public IssuedQuoteSnapshot {
        if (quoteId == null || quoteId.isBlank() || ownerCustomerId == null || ownerCustomerId.isBlank()) {
            throw new IllegalArgumentException("Issued quote reference and owner are required");
        }
        Objects.requireNonNull(presentedPrice, "Server-issued presented price is required");
        // Revalidate historical delivery details through DeliveryQuoteService, including missing details.
    }

    boolean belongsTo(CustomerIdentityProvider.Authenticated customer, String requestedQuoteId) {
        return quoteId.equals(requestedQuoteId) && ownerCustomerId.equals(customer.customerId());
    }
}
