package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
@Profile("!worker")
public class UserRepository {
    private static final String COLUMNS =
            "id, email, password_hash, full_name, phone, role, status, google_id, business_name, registration_no, business_address";

    private static final RowMapper<UserAccount> MAPPER = (rs, rowNum) -> new UserAccount(
            rs.getLong("id"),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getString("full_name"),
            rs.getString("phone"),
            Role.valueOf(rs.getString("role")),
            AccountStatus.valueOf(rs.getString("status")),
            rs.getString("google_id"),
            rs.getString("business_name"),
            rs.getString("registration_no"),
            rs.getString("business_address"));

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<UserAccount> findByEmail(String email) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE lower(email) = lower(?)", MAPPER, email)
                .stream().findFirst();
    }

    public Optional<UserAccount> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public boolean existsByEmail(String email) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = lower(?)", Integer.class, email);
        return count != null && count > 0;
    }

    public List<UserAccount> list(Role role, AccountStatus status) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM users WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (role != null) { sql.append(" AND role = ?"); args.add(role.name()); }
        if (status != null) { sql.append(" AND status = ?"); args.add(status.name()); }
        sql.append(" ORDER BY id");
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public long insert(NewUser u) {
        Long id = jdbc.queryForObject(
                "INSERT INTO users (email, password_hash, full_name, phone, role, status, google_id, business_name, registration_no, business_address) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class,
                u.email(), u.passwordHash(), u.fullName(), u.phone(), u.role().name(), u.status().name(),
                u.googleId(), u.businessName(), u.registrationNo(), u.businessAddress());
        return Objects.requireNonNull(id);
    }

    public void updateProfile(long id, String fullName, String phone) {
        jdbc.update("UPDATE users SET full_name = ?, phone = ?, updated_at = now() WHERE id = ?", fullName, phone, id);
    }

    public void updatePasswordHash(long id, String hash) {
        jdbc.update("UPDATE users SET password_hash = ?, updated_at = now() WHERE id = ?", hash, id);
    }

    public void setStatus(long id, AccountStatus status) {
        jdbc.update("UPDATE users SET status = ?, updated_at = now() WHERE id = ?", status.name(), id);
    }
}
