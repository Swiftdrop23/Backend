package swiftdrop.backend.admin;

/**
 * Helper for reading bearer tokens.
 *
 * <p>The admin-only POST /api/auth/login and /logout endpoints that used to live here were
 * merged into {@code swiftdrop.backend.auth.AuthController} (Member 1). That single sign-in now
 * serves every role, and the configured admin (SWIFTDROP_ADMIN_EMAIL / SWIFTDROP_ADMIN_PASSWORD)
 * still signs in through it. The class name is kept so existing callers keep compiling.
 */
public final class AdminAuthController {

    private AdminAuthController() {
    }

    public static String bearer(String value) {
        if (value == null || !value.startsWith("Bearer ")) {
            return null;
        }
        return value.substring(7).trim();
    }
}
