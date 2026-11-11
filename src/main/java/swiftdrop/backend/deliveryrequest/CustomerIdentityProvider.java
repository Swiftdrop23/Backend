package swiftdrop.backend.deliveryrequest;

/** Trusted authentication integration boundary; no identity is accepted from a request body. */
@FunctionalInterface
public interface CustomerIdentityProvider {

    Identity currentCustomer();

    sealed interface Identity permits Authenticated, Unauthenticated, Unavailable {}

    /** Must be derived from real authentication and customer-role checks by the future adapter. */
    record Authenticated(String customerId) implements Identity {
        public Authenticated {
            if (customerId == null || customerId.isBlank()) {
                throw new IllegalArgumentException("Authenticated customer identifier is required");
            }
        }
    }

    record Unauthenticated() implements Identity {}

    record Unavailable() implements Identity {}
}
