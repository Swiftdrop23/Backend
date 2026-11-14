package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
@Profile("!worker")
public class RefreshTokenRepository {
    private final JdbcTemplate jdbc;

    public RefreshTokenRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(long userId, String tokenHash, Instant expiresAt) {
        jdbc.update("INSERT INTO refresh_tokens (user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                userId, tokenHash, Timestamp.from(expiresAt));
    }

    /** Single-use: marks the token revoked and returns its owner, or empty if unknown, used, revoked or expired. */
    public Optional<Long> consume(String tokenHash) {
        List<Long> owners = jdbc.query(
                "UPDATE refresh_tokens SET revoked_at = now() "
                        + "WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > now() RETURNING user_id",
                (rs, rowNum) -> rs.getLong(1), tokenHash);
        return owners.stream().findFirst();
    }

    public void revoke(String tokenHash) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = ? AND revoked_at IS NULL", tokenHash);
    }

    public void revokeAllForUser(long userId) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", userId);
    }
}
