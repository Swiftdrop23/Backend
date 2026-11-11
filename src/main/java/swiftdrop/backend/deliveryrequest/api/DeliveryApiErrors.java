package swiftdrop.backend.deliveryrequest.api;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

// Do not change error contracts on other members' authentication/dispatch controllers.
@RestControllerAdvice(assignableTypes = {DeliveryController.class, DeliveryCancellationController.class,
        CustomerDeliveryQueryController.class, swiftdrop.backend.parcel.ParcelController.class})
public class DeliveryApiErrors {
    @ExceptionHandler(DeliveryApiException.class)
    ResponseEntity<Map<String, Object>> domain(DeliveryApiException ex) {
        Map<String,Object> body = new LinkedHashMap<>();
        body.put("code", ex.code); body.put("message", ex.getMessage()); body.put("fieldErrors", ex.fields);
        if (ex.revisedQuote != null) body.put("revisedQuote", ex.revisedQuote);
        return ResponseEntity.status(ex.status).body(body);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    ResponseEntity<Map<String, Object>> malformed(Exception ignored) {
        return ResponseEntity.badRequest().body(Map.of("code", "MALFORMED_REQUEST", "message", "Invalid request fields or decimal values."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> storage(DataAccessException ignored, HttpServletRequest request) {
        boolean cancellation = request.getMethod().equals("POST") && request.getRequestURI().endsWith("/customer/deliveries/cancel");
        boolean confirmation = request.getMethod().equals("POST") && request.getRequestURI().endsWith("/customer/deliveries");
        return ResponseEntity.status(503).body(Map.of("code", confirmation || cancellation ? "OUTCOME_UNKNOWN" : "STORAGE_UNAVAILABLE",
                "message", cancellation ? "The cancellation outcome could not be verified. Retry cancellation for the same tracking number."
                        : confirmation ? "The outcome could not be verified. Retry the same quote and recipient details."
                        : "Delivery storage is unavailable."));
    }
}
