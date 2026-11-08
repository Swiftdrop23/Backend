package swiftdrop.backend.parcel.event;

public record ParcelCreatedEvent(
        Long parcelId,
        String trackingNumber,
        String receiverName,
        String receiverAddress
) {}