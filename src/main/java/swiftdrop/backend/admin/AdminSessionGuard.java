package swiftdrop.backend.admin;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;

@Component
public class AdminSessionGuard {
    private final AdminSessionService sessions;

    public AdminSessionGuard(AdminSessionService sessions) { this.sessions = sessions; }

    public void requireAdmin(HttpServletRequest request) {
        String token = AdminAuthController.bearer(request.getHeader("Authorization"));
        if (!sessions.isActive(token)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin login required.");
    }
}
