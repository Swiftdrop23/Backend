package swiftdrop.backend.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

/**
 * Admin check used by the admin controllers. Accepts a signed-in ADMIN account (JWT from
 * Member 1's sign-in) and, for backward compatibility, an active legacy admin session token.
 */
@Component
public class AdminSessionGuard {

    private final AdminSessionService sessions;

    public AdminSessionGuard(AdminSessionService sessions) {
        this.sessions = sessions;
    }

    public void requireAdmin(HttpServletRequest request) {
        AuthUser user = CurrentUser.find(request).orElse(null);
        if (user != null && user.role() == Role.ADMIN) {
            return;
        }
        String token = AdminAuthController.bearer(request.getHeader("Authorization"));
        if (!sessions.isActive(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        }
    }
}
