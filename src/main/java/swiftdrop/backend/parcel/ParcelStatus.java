package swiftdrop.backend.parcel;

public enum ParcelStatus {
    CREATED,
    PENDING,
    PICKED_UP,
    IN_TRANSIT,
    OUT_FOR_DELIVERY,
    DELIVERED,
    /** Courier could not deliver (Member 7 failure outcome). */
    FAILED,
    CANCELLED
}
