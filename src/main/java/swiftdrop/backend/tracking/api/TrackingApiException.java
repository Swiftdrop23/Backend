package swiftdrop.backend.tracking.api;

public final class TrackingApiException extends RuntimeException {
    public final int status;
    public final String code;

    public TrackingApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static TrackingApiException parcelNotFound() {
        return new TrackingApiException(404, "PARCEL_NOT_FOUND", "We could not find that parcel.");
    }
}
