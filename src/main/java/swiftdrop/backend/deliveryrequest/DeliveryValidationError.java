package swiftdrop.backend.deliveryrequest;

/** Stable field path and domain code, with a human-readable explanation. */
public record DeliveryValidationError(String field, Code code, String message) {

    public enum Code {
        REQUIRED,
        MUST_BE_POSITIVE
    }
}
