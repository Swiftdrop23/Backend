package swiftdrop.backend.deliveryrequest;

/** Authoritative ownership check. The future adapter must coordinate this with quote lookup/consumption. */
@FunctionalInterface
public interface QuoteOwnershipChecker {

    Access check(String authenticatedCustomerId, String quoteId);

    enum Access {
        OWNED,
        NOT_FOUND_OR_NOT_OWNED,
        UNAVAILABLE
    }
}
