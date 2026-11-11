package swiftdrop.backend.deliveryrequest;

/** Implementations must check ownership and current pickup state atomically with the status write. */
@FunctionalInterface
public interface DeliveryCancellationStore {
    DeliveryCancellationResult cancelOwned(CustomerIdentityProvider.Authenticated customer, String trackingNumber);
}
