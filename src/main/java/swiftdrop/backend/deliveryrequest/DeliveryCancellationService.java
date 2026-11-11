package swiftdrop.backend.deliveryrequest;

import java.util.Objects;

/** Uses the same trusted identity boundary as confirmed creation; no request-supplied owner. */
public final class DeliveryCancellationService {
    private final CustomerIdentityProvider identity;
    private final DeliveryCancellationStore store;

    public DeliveryCancellationService(CustomerIdentityProvider identity, DeliveryCancellationStore store) {
        this.identity = Objects.requireNonNull(identity);
        this.store = Objects.requireNonNull(store);
    }

    public DeliveryCancellationResult cancel(String trackingNumber) {
        return switch (Objects.requireNonNull(identity.currentCustomer())) {
            case CustomerIdentityProvider.Unauthenticated ignored -> new DeliveryCancellationResult.Unauthenticated();
            case CustomerIdentityProvider.Unavailable ignored -> new DeliveryCancellationResult.Unavailable();
            case CustomerIdentityProvider.Authenticated customer -> trackingNumber == null || trackingNumber.isBlank()
                    ? new DeliveryCancellationResult.Invalid()
                    : store.cancelOwned(customer, trackingNumber.strip());
        };
    }
}
