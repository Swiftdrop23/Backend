package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import swiftdrop.backend.auth.AuthDtos.Address;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
@Profile("!worker")
public class AddressRepository {
    private static final RowMapper<Address> MAPPER =
            (rs, rowNum) -> new Address(rs.getLong("id"), rs.getString("label"), rs.getString("address"));

    private final JdbcTemplate jdbc;

    public AddressRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Address> list(long userId) {
        return jdbc.query("SELECT id, label, address FROM user_addresses WHERE user_id = ? ORDER BY id", MAPPER, userId);
    }

    public Address insert(long userId, String label, String address) {
        Long id = jdbc.queryForObject(
                "INSERT INTO user_addresses (user_id, label, address) VALUES (?, ?, ?) RETURNING id",
                Long.class, userId, label, address);
        return new Address(Objects.requireNonNull(id), label, address);
    }

    /** Only updates a row that belongs to this user. */
    public Optional<Address> update(long userId, long id, String label, String address) {
        int changed = jdbc.update("UPDATE user_addresses SET label = ?, address = ? WHERE id = ? AND user_id = ?",
                label, address, id, userId);
        return changed == 0 ? Optional.empty() : Optional.of(new Address(id, label, address));
    }

    public boolean delete(long userId, long id) {
        return jdbc.update("DELETE FROM user_addresses WHERE id = ? AND user_id = ?", id, userId) > 0;
    }
}
