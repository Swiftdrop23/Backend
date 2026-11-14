package swiftdrop.backend.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Same rules as the React forms (utils/validate.ts), enforced again on the server. */
final class AuthValidation {
    private static final Pattern PHONE = Pattern.compile("^0\\d{9}$");
    private static final Pattern LETTER = Pattern.compile(".*\\p{L}.*");
    private static final Pattern DIGIT = Pattern.compile(".*\\d.*");

    private AuthValidation() {}

    static String email(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** Sri Lankan mobile format, spaces ignored: 0771234567. */
    static String phone(String value) {
        String cleaned = value == null ? "" : value.replaceAll("\\s+", "");
        if (!PHONE.matcher(cleaned).matches()) {
            throw new AuthException(400, "Enter a valid 10-digit phone number starting with 0.");
        }
        return cleaned;
    }

    /** Empty phone is allowed (Google accounts, staff); anything else must be valid. */
    static String optionalPhone(String value) {
        return value == null || value.isBlank() ? null : phone(value);
    }

    /** At least 8 characters, a letter and a number. 72 bytes is the BCrypt limit. */
    static void password(String value) {
        boolean ok = value != null && value.length() >= 8
                && value.getBytes(StandardCharsets.UTF_8).length <= 72
                && LETTER.matcher(value).matches() && DIGIT.matcher(value).matches();
        if (!ok) {
            throw new AuthException(400, "Password must be 8-72 characters and include a letter and a number.");
        }
    }
}
