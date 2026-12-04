package swiftdrop.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.admin.AdminAuthController;
import swiftdrop.backend.admin.AdminSessionService;

import java.util.LinkedHashMap;
import java.util.Map;

/** Sign-in, registration, tokens and the signed-in user's own profile (Member 1). */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    static final String PHONE_PATTERN = "^$|^0\\d{9}$";

    public record LoginRequest(@NotBlank @Email @Size(max = 254) String email,
                               @NotBlank @Size(max = 128) String password) {}

    public record RegisterCustomerRequest(@NotBlank @Size(max = 200) String fullName,
                                          @NotBlank @Email @Size(max = 254) String email,
                                          @Pattern(regexp = PHONE_PATTERN, message = "Use a 10-digit phone number starting with 0") String phone,
                                          @NotBlank @Size(max = 128) String password) {}

    public record RefreshRequest(@NotBlank String refreshToken) {}

    public record LogoutRequest(String refreshToken) {}

    public record ForgotPasswordRequest(@NotBlank @Email String email) {}

    public record ResetPasswordRequest(@NotBlank String token, @NotBlank @Size(max = 128) String password) {}

    public record UpdateProfileRequest(@NotBlank @Size(max = 200) String fullName,
                                       @Pattern(regexp = PHONE_PATTERN, message = "Use a 10-digit phone number starting with 0") String phone) {}

    public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank @Size(max = 128) String newPassword) {}

    public record UserView(String id, String name, String email, String role) {
        static UserView of(AuthUser user) {
            return new UserView(user.id(), user.name(), user.email(), user.role().name());
        }
    }

    public record LoginResponse(String token, String refreshToken, long expiresIn, UserView user) {
        static LoginResponse of(AuthService.AuthResult result) {
            return new LoginResponse(result.token(), result.refreshToken(), result.expiresIn(), UserView.of(result.user()));
        }
    }

    public record ProfileView(String id, String fullName, String email, String phone, String role) {}

    private final AuthService auth;
    private final LoginRateLimiter limiter;
    private final AdminSessionService adminSessions;
    private final UserStore users;

    public AuthController(AuthService auth, LoginRateLimiter limiter, AdminSessionService adminSessions, UserStore users) {
        this.auth = auth;
        this.limiter = limiter;
        this.adminSessions = adminSessions;
        this.users = users;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        limiter.check("login", http.getRemoteAddr(), request.email());
        AuthService.AuthResult result = auth.login(request.email(), request.password());
        limiter.reset("login", http.getRemoteAddr(), request.email());
        return LoginResponse.of(result);
    }

    @PostMapping("/register/customer")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> registerCustomer(@Valid @RequestBody RegisterCustomerRequest request, HttpServletRequest http) {
        limiter.check("register", http.getRemoteAddr(), null);
        UserStore.UserRecord user = auth.registerCustomer(request.fullName(), request.email(), request.phone(), request.password());
        return Map.of("ok", true, "id", user.id());
    }

    @PostMapping("/refresh")
    public LoginResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return LoginResponse.of(auth.refresh(request.refreshToken()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestBody(required = false) LogoutRequest request, HttpServletRequest http) {
        if (request != null) {
            auth.logout(request.refreshToken());
        }
        adminSessions.revoke(AdminAuthController.bearer(http.getHeader("Authorization")));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    public Map<String, Object> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest http) {
        limiter.check("forgot", http.getRemoteAddr(), request.email());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        auth.forgotPassword(request.email()).ifPresent(token -> body.put("resetToken", token));
        return body;
    }

    @PostMapping("/reset-password")
    public Map<String, Object> resetPassword(@Valid @RequestBody ResetPasswordRequest request, HttpServletRequest http) {
        limiter.check("reset", http.getRemoteAddr(), null);
        auth.resetPassword(request.token(), request.password());
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public ProfileView me(HttpServletRequest http) {
        AuthUser user = CurrentUser.require(http);
        if (!user.isStoredUser()) {
            return new ProfileView(user.id(), user.name(), user.email(), null, user.role().name());
        }
        UserStore.UserRecord stored = auth.requireStoredUser(user);
        return new ProfileView(stored.id(), stored.fullName(), stored.email(), stored.phone(), stored.role().name());
    }

    @PutMapping("/me")
    public ProfileView updateMe(@Valid @RequestBody UpdateProfileRequest request, HttpServletRequest http) {
        UserStore.UserRecord stored = auth.requireStoredUser(CurrentUser.require(http));
        users.updateProfile(stored.id(), request.fullName(), request.phone());
        UserStore.UserRecord updated = users.findById(stored.id()).orElseThrow();
        return new ProfileView(updated.id(), updated.fullName(), updated.email(), updated.phone(), updated.role().name());
    }

    @PostMapping("/me/password")
    public Map<String, Object> changePassword(@Valid @RequestBody ChangePasswordRequest request, HttpServletRequest http) {
        auth.changePassword(CurrentUser.require(http), request.currentPassword(), request.newPassword());
        return Map.of("ok", true);
    }
}
