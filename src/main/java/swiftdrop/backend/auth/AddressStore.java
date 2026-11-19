package swiftdrop.backend.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** JDBC access to user_addresses (Member 1). Every query is scoped to the owner. */
@Repository
public class AddressStore {

    public record SavedAddress(long id, String label, String address, String city, boolean isDefault) {}

    private static final String COLUMNS = "id, label, address, city, is_default";

    private static final RowMapper<SavedAddress> ROW = (rs, n) -> new SavedAddress(rs.getLong("id"),
            rs.getString("label"), rs.getString("address"), rs.getString("city"), rs.getBoolean("is_default"));

    private final JdbcTemplate jdbc;

    public AddressStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SavedAddress> list(String userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM user_addresses WHERE user_id = ? ORDER BY is_default DESC, id",
                ROW, owner(userId));
    }

    public Optional<SavedAddress> find(String userId, long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM user_addresses WHERE user_id = ? AND id = ?",
                ROW, owner(userId), id).stream().findFirst();
    }

    @Transactional
    public SavedAddress create(String userId, String label, String address, String city, boolean makeDefault) {
        boolean isDefault = makeDefault || list(userId).isEmpty();
        if (isDefault) {
            clearDefault(userId);
        }
        Long id = jdbc.queryForObject("INSERT INTO user_addresses (user_id, label, address, city, is_default, created_at) "
                        + "VALUES (?,?,?,?,?, now()) RETURNING id",
                Long.class, owner(userId), label.trim(), address.trim(), trimOrNull(city), isDefault);
        return find(userId, id).orElseThrow();
    }

    @Transactional
    public Optional<SavedAddress> update(String userId, long id, String label, String address, String city, boolean makeDefault) {
        if (find(userId, id).isEmpty()) {
            return Optional.empty();
        }
        if (makeDefault) {
            clearDefault(userId);
        }
        jdbc.update("UPDATE user_addresses SET label = ?, address = ?, city = ?, is_default = (is_default OR ?) "
                + "WHERE user_id = ? AND id = ?", label.trim(), address.trim(), trimOrNull(city), makeDefault, owner(userId), id);
        return find(userId, id);
    }

    public boolean delete(String userId, long id) {
        return jdbc.update("DELETE FROM user_addresses WHERE user_id = ? AND id = ?", owner(userId), id) == 1;
    }

    private void clearDefault(String userId) {
        jdbc.update("UPDATE user_addresses SET is_default = FALSE WHERE user_id = ? AND is_default", owner(userId));
    }

    private static Long owner(String userId) {
        Long id = UserStore.toDatabaseId(userId);
        if (id == null) {
            throw new IllegalArgumentException("Saved addresses belong to users accounts only");
        }
        return id;
    }

    private static String trimOrNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
