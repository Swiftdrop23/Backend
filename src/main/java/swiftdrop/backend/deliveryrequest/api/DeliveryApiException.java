package swiftdrop.backend.deliveryrequest.api;

import swiftdrop.backend.deliveryrequest.DeliveryValidationError;
import java.util.List;

public final class DeliveryApiException extends RuntimeException {
    public final int status;
    public final String code;
    public final List<DeliveryValidationError> fields;
    public final Object revisedQuote;

    public DeliveryApiException(int status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    public DeliveryApiException(int status, String code, String message,
                                List<DeliveryValidationError> fields, Object revisedQuote) {
        super(message);
        this.status = status;
        this.code = code;
        this.fields = fields;
        this.revisedQuote = revisedQuote;
    }
}
