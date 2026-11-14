package swiftdrop.backend.courier;

import org.springframework.http.HttpStatus;

public class CourierException extends RuntimeException {
    private final HttpStatus status;
    public CourierException(HttpStatus status, String message) { super(message); this.status = status; }
    public HttpStatus status() { return status; }
    public static CourierException missing() { return new CourierException(HttpStatus.NOT_FOUND, "Delivery not found."); }
    public static CourierException invalid(String message) { return new CourierException(HttpStatus.BAD_REQUEST, message); }
}
