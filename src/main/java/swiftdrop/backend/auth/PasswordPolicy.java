package swiftdrop.backend.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Password rules shared by registration, reset and change-password (Member 1). BCrypt only uses the first 72 bytes, so longer passwords are refused. */
public final class PasswordPolicy {

    public static final String MESSAGE = "Password must be 8-72 characters and include a letter, a number and a symbol.";

    private PasswordPolicy() {
    }

    public static boolean isStrong(String password) {
        if (password == null || password.length() < 8 || password.length() > 72) {
            return false;
        }
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean digit = password.chars().anyMatch(Character::isDigit);
        boolean symbol = password.chars().anyMatch(c -> !Character.isLetterOrDigit(c) && !Character.isWhitespace(c));
        return letter && digit && symbol;
    }

    public static void require(String password) {
        if (!isStrong(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MESSAGE);
        }
    }
}
