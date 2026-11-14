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
public class PasswordResetRepository {
    private final JdbcTemplate jdbc;

    public PasswordResetRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(long userId, String tokenHash, Instant expiresAt) {
        jdbc.update("INSERT INTO password_reset_tokens (user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                userId, tokenHash, Timestamp.from(expiresAt));
    }

    /** Single-use: returns the owner and marks the token used, or empty if unknown, used or expired. */
    public Optional<Long> consume(String tokenHash) {
        List<Long> owners = jdbc.query(
                "UPDATE password_reset_tokens SET used_at = now() "
                        + "WHERE token_hash = ? AND used_at IS NULL AND expires_at > now() RETURNING user_id",
                (rs, rowNum) -> rs.getLong(1), tokenHash);
        return owners.stream().findFirst();
    }
}
