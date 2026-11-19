package swiftdrop.backend.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Refresh tokens and password-reset tokens (Member 1).
 * Only a SHA-256 hash of each token is stored, so a database leak does not reveal usable tokens.
 * Refresh tokens of users rows use user_id; merchants and the configured admin use subject.
 */
@Repository
public class TokenStore {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;

    public TokenStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- refresh tokens ----

    public String issueRefreshToken(String subject, Duration ttl) {
        String raw = newToken();
        Long userId = UserStore.toDatabaseId(subject);
        jdbc.update("INSERT INTO refresh_tokens (user_id, subject, token_hash, expires_at, created_at) VALUES (?,?,?,?, now())",
                userId, userId == null ? subject : null, hash(raw), Timestamp.from(Instant.now().plus(ttl)));
        return raw;
    }

    /** Uses a refresh token once: returns its subject and revokes it, or empty if invalid/expired/used. */
    public Optional<String> consumeRefreshToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        List<String> subjects = jdbc.queryForList(
                "UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = ? AND revoked_at IS NULL "
                        + "AND expires_at > now() RETURNING COALESCE(subject, user_id::text)", String.class, hash(raw));
        return subjects.stream().findFirst();
    }

    public void revokeRefreshToken(String raw) {
        if (raw != null && !raw.isBlank()) {
            jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = ? AND revoked_at IS NULL", hash(raw));
        }
    }

    public void revokeAllFor(String subject) {
        Long userId = UserStore.toDatabaseId(subject);
        if (userId != null) {
            jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", userId);
        } else {
            jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE subject = ? AND revoked_at IS NULL", subject);
        }
    }

    // ---- password reset tokens ----

    public String issueResetToken(String userId, Duration ttl) {
        String raw = newToken();
        jdbc.update("INSERT INTO password_reset_tokens (user_id, token_hash, expires_at, created_at) VALUES (?,?,?, now())",
                UserStore.toDatabaseId(userId), hash(raw), Timestamp.from(Instant.now().plus(ttl)));
        return raw;
    }

    public Optional<String> consumeResetToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        List<String> users = jdbc.queryForList(
                "UPDATE password_reset_tokens SET used_at = now() WHERE token_hash = ? AND used_at IS NULL "
                        + "AND expires_at > now() RETURNING user_id::text", String.class, hash(raw));
        return users.stream().findFirst();
    }

    // ---- helpers ----

    static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
