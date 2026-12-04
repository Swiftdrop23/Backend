package swiftdrop.backend.auth;

import java.util.Objects;

/**
 * The signed-in account carried inside an access token.
 *
 * @param id         subject: a users.id, "merchant-{id}" for merchants or "admin-config" for the configured admin
 * @param merchantId merchants.id for MERCHANT accounts, otherwise null
 */
public record AuthUser(String id, String email, String name, Role role, Long merchantId) {

    public static final String CONFIG_ADMIN_ID = "admin-config";
    public static final String MERCHANT_PREFIX = "merchant-";

    public AuthUser {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
    }

    /** True for accounts stored in the users table (not merchants or the configured admin). */
    public boolean isStoredUser() {
        return !id.startsWith(MERCHANT_PREFIX) && !CONFIG_ADMIN_ID.equals(id);
    }
}
