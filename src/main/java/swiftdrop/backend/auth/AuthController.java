package swiftdrop.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.AuthDtos.ForgotPasswordRequest;
import swiftdrop.backend.auth.AuthDtos.LoginRequest;
import swiftdrop.backend.auth.AuthDtos.OkResponse;
import swiftdrop.backend.auth.AuthDtos.RegisterCustomerRequest;
import swiftdrop.backend.auth.AuthDtos.RegisterMerchantRequest;
import swiftdrop.backend.auth.AuthDtos.ResetPasswordRequest;
import swiftdrop.backend.auth.AuthDtos.SessionResponse;
import swiftdrop.backend.auth.AuthDtos.UserView;
import swiftdrop.backend.auth.AuthService.AuthResult;
import java.util.Map;

/** Public endpoints (no token needed): register, login, refresh, logout, forgot/reset password. */
@RestController
@RequestMapping("/api/auth")
@Profile("!worker")
public class AuthController {
    private final AuthService auth;
    private final RefreshCookies cookies;

    public AuthController(AuthService auth, RefreshCookies cookies) {
        this.auth = auth;
        this.cookies = cookies;
    }

    @PostMapping("/register/customer")
    public ResponseEntity<OkResponse> registerCustomer(@Valid @RequestBody RegisterCustomerRequest body) {
        auth.registerCustomer(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(new OkResponse(true));
    }

    @PostMapping("/register/merchant")
    public ResponseEntity<OkResponse> registerMerchant(@Valid @RequestBody RegisterMerchantRequest body) {
        auth.registerMerchant(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(new OkResponse(true));
    }

    @PostMapping("/login")
    public ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        return session(auth.login(body, request.getRemoteAddr()));
    }

    /** Called by the React app when the 15-minute access token is about to expire. Uses the HttpOnly cookie. */
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
        try {
            return session(auth.refresh(refreshToken));
        } catch (AuthException e) {
            return ResponseEntity.status(e.status())
                    .header(HttpHeaders.SET_COOKIE, cookies.clear())
                    .body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
        auth.logout(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear()).build();
    }

    @PostMapping("/forgot-password")
    public OkResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest body) {
        auth.forgotPassword(body.email());
        return new OkResponse(true);
    }

    @PostMapping("/reset-password")
    public OkResponse resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        auth.resetPassword(body.token(), body.password());
        return new OkResponse(true);
    }

    private ResponseEntity<SessionResponse> session(AuthResult result) {
        SessionResponse body = new SessionResponse(result.accessToken(),
                new UserView(result.user().fullName(), result.user().role().name()));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.issue(result.refreshToken())).body(body);
    }
}
