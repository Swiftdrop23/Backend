package swiftdrop.backend.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AdminAuthController {
    private final AdminSessionService sessions;

    public AdminAuthController(AdminSessionService sessions) { this.sessions = sessions; }

    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}
    public record User(String name, String role) {}
    public record LoginResponse(String token, User user) {}

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        if (!sessions.configured()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Admin login is not configured on this server."));
        }
        if (!sessions.credentialsMatch(request.email(), request.password())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Email or password is incorrect."));
        }
        return ResponseEntity.ok(new LoginResponse(sessions.createSession(), new User("SwiftDrop Admin", "ADMIN")));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader(name = "Authorization", required = false) String authorization) {
        sessions.revoke(bearer(authorization));
        return ResponseEntity.noContent().build();
    }

    static String bearer(String value) {
        if (value == null || !value.startsWith("Bearer ")) return null;
        return value.substring(7).trim();
    }
}
