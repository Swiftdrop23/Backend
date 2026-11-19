package swiftdrop.backend.auth;

/** The roles a signed-in SwiftDrop account can have (Member 1 RBAC). */
public enum Role {
    CUSTOMER,
    MERCHANT,
    COURIER,
    DISPATCHER,
    ADMIN;

    /** Parses a role name case-insensitively; returns null when it is not a known role. */
    public static Role parse(String value) {
        if (value == null) {
            return null;
        }
        for (Role role : values()) {
            if (role.name().equalsIgnoreCase(value.trim())) {
                return role;
            }
        }
        return null;
    }
}
