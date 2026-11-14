package swiftdrop.backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import swiftdrop.backend.auth.AuthDtos.LoginRequest;
import swiftdrop.backend.auth.AuthDtos.RegisterCustomerRequest;
import swiftdrop.backend.auth.AuthDtos.RegisterMerchantRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

@Service
@Profile("!worker")
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String EXPIRED = "Your session has expired. Please log in again.";

    public record AuthResult(String accessToken, String refreshToken, UserAccount user) {}

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetRepository resets;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private final LoginRateLimiter limiter;
    private final long refreshDays;
    private final boolean logResetLinks;
    private final String frontendUrl;
    /** Compared against when the email is unknown, so "no such user" takes as long as "wrong password". */
    private final String dummyHash;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordResetRepository resets,
                       JwtService jwt, PasswordEncoder encoder, LoginRateLimiter limiter,
                       @Value("${swiftdrop.auth.refresh-token-days:7}") long refreshDays,
                       @Value("${swiftdrop.auth.log-reset-links:false}") boolean logResetLinks,
                       @Value("${swiftdrop.auth.frontend-url:http://localhost:5173}") String frontendUrl) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.resets = resets;
        this.jwt = jwt;
        this.encoder = encoder;
        this.limiter = limiter;
        this.refreshDays = refreshDays;
        this.logResetLinks = logResetLinks;
        this.frontendUrl = frontendUrl;
        this.dummyHash = encoder.encode("not-a-real-password-1");
    }

    // ---------- registration ----------

    public void registerCustomer(RegisterCustomerRequest r) {
        AuthValidation.password(r.password());
        createUser(new NewUser(AuthValidation.email(r.email()), encoder.encode(r.password()), r.fullName().trim(),
                AuthValidation.phone(r.phone()), Role.CUSTOMER, AccountStatus.ACTIVE, null, null, null, null));
    }

    /** Merchants cannot log in until an admin approves them. */
    public void registerMerchant(RegisterMerchantRequest r) {
        AuthValidation.password(r.password());
        createUser(new NewUser(AuthValidation.email(r.email()), encoder.encode(r.password()), r.fullName().trim(),
                AuthValidation.phone(r.phone()), Role.MERCHANT, AccountStatus.PENDING, null,
                r.businessName().trim(), r.registrationNo().trim(), r.address().trim()));
    }

    /** Used by the admin screens to create couriers, dispatchers and admins. */
    public long createUser(NewUser user) {
        try {
            return users.insert(user);
        } catch (DuplicateKeyException e) {
            throw new AuthException(409, "An account with this email already exists.");
        }
    }

    // ---------- login / refresh / logout ----------

    public AuthResult login(LoginRequest r, String clientIp) {
        String email = AuthValidation.email(r.email());
        String limitKey = email + "|" + clientIp;
        limiter.check(limitKey);

        UserAccount user = users.findByEmail(email).orElse(null);
        boolean hasPassword = user != null && user.passwordHash() != null;
        boolean tooLong = r.password().getBytes(StandardCharsets.UTF_8).length > 72;
        boolean matches = encoder.matches(tooLong ? "x" : r.password(), hasPassword ? user.passwordHash() : dummyHash);
        if (!hasPassword || tooLong || !matches) {
            limiter.recordFailure(limitKey);
            throw new AuthException(401, "Email or password is incorrect.");
        }
        limiter.reset(limitKey);

        assertMayLogin(user);
        Role wanted = parseRole(r.role());
        if (wanted != null && wanted != user.role()) {
            throw new AuthException(403, "This account is not a " + wanted.name().toLowerCase(Locale.ROOT)
                    + " account. Please sign in with the correct role.");
        }
        return issueSession(user);
    }

    /** Rotates the refresh token: the old one is spent and a new one is returned. */
    public AuthResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) throw new AuthException(401, EXPIRED);
        long userId = refreshTokens.consume(TokenHasher.sha256(rawRefreshToken))
                .orElseThrow(() -> new AuthException(401, EXPIRED));
        UserAccount user = users.findById(userId).orElseThrow(() -> new AuthException(401, EXPIRED));
        if (user.status() != AccountStatus.ACTIVE) {
            refreshTokens.revokeAllForUser(userId);
            throw new AuthException(401, EXPIRED);
        }
        return issueSession(user);
    }

    public void logout(String rawRefreshToken) {
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            refreshTokens.revoke(TokenHasher.sha256(rawRefreshToken));
        }
    }

    public AuthResult issueSession(UserAccount user) {
        String rawRefresh = TokenHasher.newToken();
        refreshTokens.insert(user.id(), TokenHasher.sha256(rawRefresh), Instant.now().plus(Duration.ofDays(refreshDays)));
        return new AuthResult(jwt.issueAccessToken(user), rawRefresh, user);
    }

    // ---------- passwords ----------

    /** Always succeeds from the caller's point of view, so the form cannot be used to discover which emails exist. */
    public void forgotPassword(String emailInput) {
        users.findByEmail(AuthValidation.email(emailInput))
                .filter(u -> u.status() == AccountStatus.ACTIVE && u.passwordHash() != null)
                .ifPresent(u -> {
                    String raw = TokenHasher.newToken();
                    resets.insert(u.id(), TokenHasher.sha256(raw), Instant.now().plus(Duration.ofMinutes(30)));
                    // There is no email service in this project yet. For development the link is printed in the server log.
                    if (logResetLinks) {
                        log.info("DEV ONLY - password reset link for {}: {}/reset-password?token={}", u.email(), frontendUrl, raw);
                    }
                });
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        AuthValidation.password(newPassword);
        long userId = resets.consume(TokenHasher.sha256(rawToken))
                .orElseThrow(() -> new AuthException(400, "This reset link is invalid or has expired."));
        users.updatePasswordHash(userId, encoder.encode(newPassword));
        refreshTokens.revokeAllForUser(userId);
    }

    /** Signs out every other device and returns a fresh session for the current one. */
    @Transactional
    public AuthResult changePassword(long userId, String currentPassword, String newPassword) {
        UserAccount user = users.findById(userId).orElseThrow(() -> new AuthException(401, EXPIRED));
        if (user.passwordHash() == null || currentPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(currentPassword, user.passwordHash())) {
            throw new AuthException(400, "Your current password is incorrect.");
        }
        AuthValidation.password(newPassword);
        users.updatePasswordHash(userId, encoder.encode(newPassword));
        refreshTokens.revokeAllForUser(userId);
        return issueSession(user);
    }

    // ---------- helpers ----------

    private void assertMayLogin(UserAccount user) {
        switch (user.status()) {
            case ACTIVE -> { }
            case PENDING -> throw new AuthException(403, "Your merchant application is awaiting admin approval.");
            case REJECTED -> throw new AuthException(403, "Your merchant application was not approved.");
            case DISABLED -> throw new AuthException(403, "This account has been disabled. Contact SwiftDrop support.");
        }
    }

    private static Role parseRole(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Role.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new AuthException(400, "Unknown role.");
        }
    }
}
