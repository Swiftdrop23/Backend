package swiftdrop.backend.deliveryrequest.api;

import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;

/** No bearer parsing, body identity, local-storage roles, or fallback users. Member 1 owns authentication. */
public final class DeliveryAccess {
    private final CustomerIdentityProvider identity;
    private final boolean enabled;

    public DeliveryAccess(CustomerIdentityProvider identity, boolean enabled) { this.identity = identity; this.enabled = enabled; }

    public CustomerIdentityProvider.Authenticated customer() {
        return switch (identity.currentCustomer()) {
            case CustomerIdentityProvider.Authenticated customer -> customer;
            case CustomerIdentityProvider.Unauthenticated ignored -> throw new DeliveryApiException(401,
                    "UNAUTHENTICATED", "Sign in with an authenticated customer account.");
            case CustomerIdentityProvider.Unavailable ignored -> throw new DeliveryApiException(503,
                    "AUTHENTICATION_UNAVAILABLE", "Customer authentication is not connected yet.");
        };
    }

    public void requirePersistence() {
        if (!enabled) throw new DeliveryApiException(503, "DELIVERY_UNAVAILABLE", "Delivery persistence is not enabled.");
    }

    public boolean persistenceEnabled() { return enabled; }
}
