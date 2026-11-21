package swiftdrop.backend.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * JDBC access to the users table (Member 1). users.id is a BIGINT; the rest of the app sees it
 * as text (for example customer_id = "12"), so ids are passed around as strings.
 */
@Repository
public class UserStore {

    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";

    /** A row of the users table. passwordHash is null for Google-only accounts and is never sent to clients. */
    public record UserRecord(String id, String email, String fullName, String phone, String passwordHash,
                             Role role, String status, Instant createdAt) {

        public boolean enabled() {
            return ACTIVE.equals(status);
        }

        public AuthUser toAuthUser() {
            return new AuthUser(id, email, fullName, role, null);
        }
    }

    private static final String COLUMNS = "id, email, full_name, phone, password_hash, role, status, created_at";

    private static final RowMapper<UserRecord> ROW = (rs, n) -> {
        Timestamp created = rs.getTimestamp("created_at");
        return new UserRecord(String.valueOf(rs.getLong("id")), rs.getString("email"), rs.getString("full_name"),
                rs.getString("phone"), rs.getString("password_hash"), Role.valueOf(rs.getString("role")),
                rs.getString("status"), created == null ? null : created.toInstant());
    };

    private final JdbcTemplate jdbc;

    public UserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Parses a users.id; anything that is not a number (merchant/admin subjects) gives null. */
    public static Long toDatabaseId(String id) {
        if (id == null) {
            return null;
        }
        try {
            return Long.valueOf(id.trim());
        } catch (NumberFormatException notAUser) {
            return null;
        }
    }

    public Optional<UserRecord> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE lower(email) = lower(?)", ROW, email.trim())
                .stream().findFirst();
    }

    public Optional<UserRecord> findById(String id) {
        Long dbId = toDatabaseId(id);
        if (dbId == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id = ?", ROW, dbId).stream().findFirst();
    }

    public boolean emailExists(String email) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = lower(?)", Integer.class, email.trim());
        return count != null && count > 0;
    }

    public UserRecord create(String email, String fullName, String phone, String passwordHash, Role role) {
        Long id = jdbc.queryForObject(
                "INSERT INTO users (email, full_name, phone, password_hash, role, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?, now(), now()) RETURNING id",
                Long.class, email.trim(), fullName.trim(), blankToNull(phone), passwordHash, role.name(), ACTIVE);
        if (role == Role.COURIER) {
            ensureCourierProfile(String.valueOf(id));
        }
        return findById(String.valueOf(id)).orElseThrow();
    }

    public void updateProfile(String id, String fullName, String phone) {
        jdbc.update("UPDATE users SET full_name = ?, phone = ?, updated_at = now() WHERE id = ?",
                fullName.trim(), blankToNull(phone), toDatabaseId(id));
    }

    public void updatePassword(String id, String passwordHash) {
        jdbc.update("UPDATE users SET password_hash = ?, updated_at = now() WHERE id = ?", passwordHash, toDatabaseId(id));
    }

    public boolean setEnabled(String id, boolean enabled) {
        Long dbId = toDatabaseId(id);
        return dbId != null && jdbc.update("UPDATE users SET status = ?, updated_at = now() WHERE id = ?",
                enabled ? ACTIVE : DISABLED, dbId) == 1;
    }

    public boolean setRole(String id, Role role) {
        Long dbId = toDatabaseId(id);
        boolean changed = dbId != null
                && jdbc.update("UPDATE users SET role = ?, updated_at = now() WHERE id = ?", role.name(), dbId) == 1;
        if (changed && role == Role.COURIER) {
            ensureCourierProfile(String.valueOf(dbId));
        }
        return changed;
    }

    /**
     * Courier accounts need a courier_profiles row (Member 7) so dispatchers can assign parcels to them.
     * courier_profiles.user_subject is the users.id the JWT carries as "sub".
     */
    public void ensureCourierProfile(String userId) {
        jdbc.update("INSERT INTO courier_profiles (user_subject) VALUES (?) ON CONFLICT (user_subject) DO NOTHING", userId);
    }

    public List<UserRecord> search(Role role, String query) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM users WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (role != null) {
            sql.append(" AND role = ?");
            args.add(role.name());
        }
        if (query != null && !query.isBlank()) {
            sql.append(" AND (lower(email) LIKE ? OR lower(full_name) LIKE ?)");
            String like = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY created_at DESC LIMIT 500");
        return jdbc.query(sql.toString(), ROW, args.toArray());
    }

    /**
     * Member 10: merchant accounts live in the merchants table (they sign in with their business email), not in
     * users. Listed for the admin with id "merchant-{id}", the business name and the application status.
     */
    public List<UserRecord> searchMerchants(String query) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, email, business_name, contact_name, phone, status, submitted_at FROM merchants WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            sql.append(" AND (lower(email) LIKE ? OR lower(business_name) LIKE ? OR lower(contact_name) LIKE ?)");
            String like = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY submitted_at DESC LIMIT 500");
        return jdbc.query(sql.toString(), (rs, n) -> {
            Timestamp submitted = rs.getTimestamp("submitted_at");
            String status = rs.getString("status");
            return new UserRecord(AuthUser.MERCHANT_PREFIX + rs.getLong("id"), rs.getString("email"),
                    rs.getString("business_name") + " (" + rs.getString("contact_name") + ")", rs.getString("phone"), null,
                    Role.MERCHANT, "APPROVED".equals(status) ? ACTIVE : status, submitted == null ? null : submitted.toInstant());
        }, args.toArray());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
