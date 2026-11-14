package swiftdrop.backend.auth;

/** Business-rule failure that is returned to the browser as {"message": "..."} with the given HTTP status. */
public class AuthException extends RuntimeException {
    private final int status;

    public AuthException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
}
