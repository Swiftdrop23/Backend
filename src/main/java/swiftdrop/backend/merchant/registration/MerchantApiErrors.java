package swiftdrop.backend.merchant.registration;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;

// Scoped to Member 4's controllers so other members' error contracts are unchanged.
@RestControllerAdvice(assignableTypes = {MerchantRegistrationController.class, MerchantAdminController.class})
public class MerchantApiErrors {

    @ExceptionHandler(MerchantApiException.class)
    ResponseEntity<Map<String, Object>> domain(MerchantApiException ex) {
        return ResponseEntity.status(ex.getStatus()).body(body(ex.getCode(), ex.getMessage(), ex.getFieldErrors()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, Object>> malformed(Exception ignored) {
        return ResponseEntity.badRequest().body(body("MALFORMED_REQUEST", "Invalid request.", Map.of()));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> storage(DataAccessException ignored) {
        return ResponseEntity.status(503).body(body("STORAGE_UNAVAILABLE", "Merchant storage is unavailable.", Map.of()));
    }

    private static Map<String, Object> body(String code, String message, Map<String, String> fieldErrors) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        body.put("fieldErrors", fieldErrors);
        return body;
    }
}
