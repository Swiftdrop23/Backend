package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.parcel.ParcelStatus;

public sealed interface DeliveryCancellationResult {
    /** A repeated cancellation returns the same current state without creating another delivery. */
    record Cancelled(String trackingNumber) implements DeliveryCancellationResult {}
    record NotFound() implements DeliveryCancellationResult {}
    record NotCancellable(ParcelStatus status) implements DeliveryCancellationResult {}
    record Invalid() implements DeliveryCancellationResult {}
    record Unauthenticated() implements DeliveryCancellationResult {}
    record Unavailable() implements DeliveryCancellationResult {}
}
