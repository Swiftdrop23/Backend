package swiftdrop.backend.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/profile")
public class AdminProfileController {
    private final AdminSessionService sessions;
    private final AdminSessionGuard guard;

    public AdminProfileController(AdminSessionService sessions, AdminSessionGuard guard) {
        this.sessions = sessions;
        this.guard = guard;
    }

    public record Profile(String fullName, String email, String role) {}

    @GetMapping
    public Profile profile(HttpServletRequest request) {
        guard.requireAdmin(request);
        return new Profile("SwiftDrop Admin", sessions.email(), "ADMIN");
    }
}
