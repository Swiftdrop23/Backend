package swiftdrop.backend.dispatcher;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class DispatcherException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public DispatcherException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}