package swiftdrop.backend.merchant.registration;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

import java.util.Map;

/** Error with the body shape the frontend expects: { code, message, fieldErrors }. */
public class MerchantApiException extends RuntimeException {

    private final HttpStatusCode status;
    private final String code;
    private final Map<String, String> fieldErrors;

    public MerchantApiException(HttpStatusCode status, String code, String message, Map<String, String> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors == null ? Map.of() : Map.copyOf(fieldErrors);
    }

    public static MerchantApiException validation(Map<String, String> fieldErrors) {
        return new MerchantApiException(HttpStatusCode.valueOf(422), "VALIDATION_FAILED",
                "Please correct the highlighted fields.", fieldErrors);
    }

    public static MerchantApiException conflict(String message) {
        return new MerchantApiException(HttpStatus.CONFLICT, "DUPLICATE_MERCHANT", message, Map.of());
    }

    public static MerchantApiException notFound() {
        return new MerchantApiException(HttpStatus.NOT_FOUND, "MERCHANT_NOT_FOUND",
                "Merchant application not found.", Map.of());
    }

    public static MerchantApiException alreadyReviewed(MerchantStatus current) {
        return new MerchantApiException(HttpStatus.CONFLICT, "ALREADY_REVIEWED",
                "This application has already been " + current.name().toLowerCase() + ".", Map.of());
    }

    public static MerchantApiException notApproved(String message) {
        return new MerchantApiException(HttpStatus.FORBIDDEN, "MERCHANT_NOT_APPROVED", message, Map.of());
    }

    public HttpStatusCode getStatus() { return status; }

    public String getCode() { return code; }

    public Map<String, String> getFieldErrors() { return fieldErrors; }
}
