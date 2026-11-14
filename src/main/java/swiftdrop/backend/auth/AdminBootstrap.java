package swiftdrop.backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import java.util.Locale;

/**
 * Creates the first admin from SWIFTDROP_ADMIN_EMAIL / SWIFTDROP_ADMIN_PASSWORD when that email has no account yet.
 * Changing the env password later does not change an existing account's password.
 */
@Component
@Profile("!worker")
public class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    public AdminBootstrap(UserRepository users, PasswordEncoder encoder,
                          @Value("${swiftdrop.admin.email:}") String email,
                          @Value("${swiftdrop.admin.password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() || password.isBlank()) {
            log.info("No SWIFTDROP_ADMIN_EMAIL / SWIFTDROP_ADMIN_PASSWORD set: no admin account will be created.");
            return;
        }
        try {
            String normalized = email.trim().toLowerCase(Locale.ROOT);
            if (!users.existsByEmail(normalized)) {
                users.insert(new NewUser(normalized, encoder.encode(password), "SwiftDrop Admin", null,
                        Role.ADMIN, AccountStatus.ACTIVE, null, null, null, null));
                log.info("Created the admin account {}", normalized);
            }
        } catch (RuntimeException e) {
            log.warn("Could not create the admin account. Has the users table been created (migration V6)? {}", e.getMessage());
        }
    }
}
