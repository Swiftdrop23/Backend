package swiftdrop.backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.admin.AdminSessionService;
import swiftdrop.backend.merchant.registration.Merchant;
import swiftdrop.backend.merchant.registration.MerchantPasswordHasher;
import swiftdrop.backend.merchant.registration.MerchantRepository;
import swiftdrop.backend.merchant.registration.MerchantStatus;

import java.time.Duration;
import java.util.Optional;

/**
 * Sign-in, registration, token refresh and password reset (Member 1).
 *
 * <p>One sign-in endpoint serves every role: accounts in the users table (customers, couriers,
 * dispatchers, admins), approved merchants from the merchants table, and the admin account
 * configured through SWIFTDROP_ADMIN_EMAIL / SWIFTDROP_ADMIN_PASSWORD.
 *
 * <p>Safe logging: only account ids are logged, never passwords, tokens or full emails.
 */
@Service
public class AuthService {

    public record AuthResult(String token, String refreshToken, long expiresIn, AuthUser user) {}

    static final String WRONG_CREDENTIALS = "Email or password is incorrect.";

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserStore users;
    private final TokenStore tokens;
    private final MerchantRepository merchants;
    private final AdminSessionService configAdmin;
    private final UserPasswordHasher hasher;
    private final MerchantPasswordHasher merchantHasher;
    private final JwtService jwt;
    private final Duration refreshTtl;
    private final boolean exposeResetTokens;

    public AuthService(UserStore users, TokenStore tokens, MerchantRepository merchants, AdminSessionService configAdmin,
                       UserPasswordHasher hasher, MerchantPasswordHasher merchantHasher, JwtService jwt,
                       @Value("${swiftdrop.auth.refresh-token-ttl-days:7}") long refreshTtlDays,
                       @Value("${swiftdrop.auth.dev-reset-tokens:false}") boolean exposeResetTokens) {
        this.users = users;
        this.tokens = tokens;
        this.merchants = merchants;
        this.configAdmin = configAdmin;
        this.hasher = hasher;
        this.merchantHasher = merchantHasher;
        this.jwt = jwt;
        this.refreshTtl = Duration.ofDays(Math.max(1, refreshTtlDays));
        this.exposeResetTokens = exposeResetTokens;
    }

    public AuthResult login(String email, String password) {
        Optional<UserStore.UserRecord> stored = users.findByEmail(email);
        if (stored.isPresent()) {
            UserStore.UserRecord user = stored.get();
            if (user.passwordHash() == null || !hasher.matches(password, user.passwordHash())) {
                throw unauthorized();
            }
            if (!user.enabled()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, switch (user.status()) {
                    case "PENDING" -> "This account is waiting for approval.";
                    case "REJECTED" -> "This account application was rejected.";
                    default -> "This account has been disabled. Please contact support.";
                });
            }
            log.info("Sign-in succeeded for user {}", user.id());
            return issue(user.toAuthUser());
        }

        Optional<Merchant> merchant = merchants.findFirstByEmailIgnoreCase(email == null ? "" : email.trim());
        if (merchant.isPresent()) {
            Merchant m = merchant.get();
            if (!merchantHasher.matches(password, m.getPasswordHash())) {
                throw unauthorized();
            }
            if (m.getStatus() == MerchantStatus.PENDING) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your merchant application is still being reviewed.");
            }
            if (m.getStatus() == MerchantStatus.REJECTED) {
                String reason = m.getRejectionReason() == null ? "" : " Reason: " + m.getRejectionReason();
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your merchant application was rejected." + reason);
            }
            log.info("Sign-in succeeded for merchant {}", m.getId());
            return issue(merchantUser(m));
        }

        if (configAdmin.credentialsMatch(email, password)) {
            log.info("Sign-in succeeded for the configured admin");
            return issue(configAdminUser());
        }
        throw unauthorized();
    }

    public UserStore.UserRecord registerCustomer(String fullName, String email, String phone, String password) {
        PasswordPolicy.require(password);
        String normalized = email.trim();
        if (users.emailExists(normalized) || merchants.existsByEmailIgnoreCase(normalized)
                || normalized.equalsIgnoreCase(configAdmin.email())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }
        UserStore.UserRecord created = users.create(normalized, fullName, phone, hasher.hash(password), Role.CUSTOMER);
        log.info("Customer account created: {}", created.id());
        return created;
    }

    /** Creates a staff account (courier, dispatcher, admin...) from the admin user-management screen. */
    public UserStore.UserRecord createUser(String fullName, String email, String phone, String password, Role role) {
        PasswordPolicy.require(password);
        if (users.emailExists(email) || merchants.existsByEmailIgnoreCase(email.trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }
        if (role == Role.MERCHANT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Merchants register through the merchant sign-up form.");
        }
        UserStore.UserRecord created = users.create(email, fullName, phone, hasher.hash(password), role);
        log.info("Staff account {} created with role {}", created.id(), role);
        return created;
    }

    /** Swaps a refresh token for a new access token and a new refresh token (rotation). */
    public AuthResult refresh(String refreshToken) {
        String subject = tokens.consumeRefreshToken(refreshToken).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your session has expired. Please sign in again."));
        AuthUser user = loadSubject(subject).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your session has expired. Please sign in again."));
        return issue(user);
    }

    public void logout(String refreshToken) {
        tokens.revokeRefreshToken(refreshToken);
    }

    /** Always succeeds so the response never reveals whether an email is registered. */
    public Optional<String> forgotPassword(String email) {
        Optional<UserStore.UserRecord> user = users.findByEmail(email).filter(UserStore.UserRecord::enabled);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        String token = tokens.issueResetToken(user.get().id(), Duration.ofMinutes(30));
        // No mail server in this project: the token is only returned when dev reset tokens are enabled.
        log.info("Password reset requested for user {}", user.get().id());
        return exposeResetTokens ? Optional.of(token) : Optional.empty();
    }

    public void resetPassword(String token, String newPassword) {
        PasswordPolicy.require(newPassword);
        String userId = tokens.consumeResetToken(token).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "This reset link is invalid or has expired."));
        users.updatePassword(userId, hasher.hash(newPassword));
        tokens.revokeAllFor(userId);
        log.info("Password reset completed for user {}", userId);
    }

    public void changePassword(AuthUser user, String currentPassword, String newPassword) {
        UserStore.UserRecord stored = requireStoredUser(user);
        if (stored.passwordHash() == null || !hasher.matches(currentPassword, stored.passwordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your current password is incorrect.");
        }
        PasswordPolicy.require(newPassword);
        users.updatePassword(stored.id(), hasher.hash(newPassword));
        tokens.revokeAllFor(stored.id());
        log.info("Password changed for user {}", stored.id());
    }

    public UserStore.UserRecord requireStoredUser(AuthUser user) {
        if (!user.isStoredUser()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This account is managed elsewhere and has no profile here.");
        }
        return users.findById(user.id()).filter(UserStore.UserRecord::enabled).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in again."));
    }

    // ---- helpers ----

    AuthResult issue(AuthUser user) {
        return new AuthResult(jwt.issue(user), tokens.issueRefreshToken(user.id(), refreshTtl), jwt.accessTtlSeconds(), user);
    }

    Optional<AuthUser> loadSubject(String subject) {
        if (AuthUser.CONFIG_ADMIN_ID.equals(subject)) {
            return configAdmin.configured() ? Optional.of(configAdminUser()) : Optional.empty();
        }
        if (subject.startsWith(AuthUser.MERCHANT_PREFIX)) {
            try {
                long id = Long.parseLong(subject.substring(AuthUser.MERCHANT_PREFIX.length()));
                return merchants.findById(id).filter(m -> m.getStatus() == MerchantStatus.APPROVED).map(AuthService::merchantUser);
            } catch (NumberFormatException malformed) {
                return Optional.empty();
            }
        }
        return users.findById(subject).filter(UserStore.UserRecord::enabled).map(UserStore.UserRecord::toAuthUser);
    }

    private AuthUser configAdminUser() {
        return new AuthUser(AuthUser.CONFIG_ADMIN_ID, configAdmin.email(), "SwiftDrop Admin", Role.ADMIN, null);
    }

    private static AuthUser merchantUser(Merchant m) {
        return new AuthUser(AuthUser.MERCHANT_PREFIX + m.getId(), m.getEmail(), m.getBusinessName(), Role.MERCHANT, m.getId());
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
    }
}
