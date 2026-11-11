package swiftdrop.backend.tracking.api;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import swiftdrop.backend.deliveryrequest.api.DeliveryApiException;

import java.util.Map;

/** Same {code, message} body shape as the delivery module, scoped to tracking controllers only. */
@RestControllerAdvice(assignableTypes = TrackingController.class)
public class TrackingApiErrors {
    @ExceptionHandler(TrackingApiException.class)
    ResponseEntity<Map<String, Object>> tracking(TrackingApiException ex) {
        return ResponseEntity.status(ex.status).body(Map.of("code", ex.code, "message", ex.getMessage()));
    }

    /** Identity and persistence checks come from the shared DeliveryAccess. */
    @ExceptionHandler(DeliveryApiException.class)
    ResponseEntity<Map<String, Object>> access(DeliveryApiException ex) {
        return ResponseEntity.status(ex.status).body(Map.of("code", ex.code, "message", ex.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, Object>> badRequest(Exception ignored) {
        return ResponseEntity.badRequest().body(Map.of("code", "MALFORMED_REQUEST", "message", "Invalid filter or page."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> storage(DataAccessException ignored) {
        return ResponseEntity.status(503).body(Map.of("code", "STORAGE_UNAVAILABLE", "message", "Tracking is unavailable."));
    }
}
