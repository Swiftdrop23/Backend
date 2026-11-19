package swiftdrop.backend.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import swiftdrop.backend.merchant.registration.MerchantPasswordHasher;

/**
 * Password hashing for the users table (Member 1): BCrypt with cost 12, the same format as the
 * accounts already in the shared database ("$2a$12$..."). PBKDF2 hashes made by the merchant
 * module are still accepted when verifying.
 */
@Component
public class UserPasswordHasher {

    private final BCryptPasswordEncoder bcrypt;
    private final MerchantPasswordHasher pbkdf2;

    @Autowired
    public UserPasswordHasher(MerchantPasswordHasher pbkdf2) {
        this(pbkdf2, 12);
    }

    /** Lower strength is only used by tests to keep them fast. */
    UserPasswordHasher(MerchantPasswordHasher pbkdf2, int strength) {
        this.bcrypt = new BCryptPasswordEncoder(strength);
        this.pbkdf2 = pbkdf2;
    }

    public String hash(String rawPassword) {
        return bcrypt.encode(rawPassword);
    }

    public boolean matches(String rawPassword, String stored) {
        if (rawPassword == null || stored == null || stored.isBlank()) {
            return false;
        }
        try {
            return stored.startsWith("$2") ? bcrypt.matches(rawPassword, stored) : pbkdf2.matches(rawPassword, stored);
        } catch (IllegalArgumentException tooLongOrMalformed) {
            return false;
        }
    }
}
