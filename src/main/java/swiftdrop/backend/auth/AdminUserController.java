package swiftdrop.backend.auth;

import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.AuthDtos.AdminUserView;
import swiftdrop.backend.auth.AuthDtos.CreateStaffRequest;
import swiftdrop.backend.auth.AuthDtos.OkResponse;
import swiftdrop.backend.auth.AuthDtos.StatusRequest;
import java.util.List;

/** Admin-only: create staff accounts, approve merchants, enable/disable users. */
@RestController
@RequestMapping("/api/admin")
@Profile("!worker")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {
    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final AuthService auth;
    private final PasswordEncoder encoder;

    public AdminUserController(UserRepository users, RefreshTokenRepository refreshTokens, AuthService auth, PasswordEncoder encoder) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.auth = auth;
        this.encoder = encoder;
    }

    @GetMapping("/users")
    public List<AdminUserView> list(@RequestParam(required = false) Role role, @RequestParam(required = false) AccountStatus status) {
        return users.list(role, status).stream().map(AdminUserController::view).toList();
    }

    @PostMapping("/users")
    public ResponseEntity<AdminUserView> createStaff(@Valid @RequestBody CreateStaffRequest body) {
        if (body.role() == Role.CUSTOMER || body.role() == Role.MERCHANT) {
            throw new AuthException(400, "Customers and merchants register themselves. Choose Courier, Dispatcher or Admin.");
        }
        AuthValidation.password(body.password());
        long id = auth.createUser(new NewUser(AuthValidation.email(body.email()), encoder.encode(body.password()),
                body.fullName().trim(), AuthValidation.optionalPhone(body.phone()), body.role(), AccountStatus.ACTIVE,
                null, null, null, null));
        return ResponseEntity.status(HttpStatus.CREATED).body(view(find(id)));
    }

    @PostMapping("/merchants/{id}/approve")
    public AdminUserView approve(@PathVariable long id) {
        return decide(id, AccountStatus.ACTIVE);
    }

    @PostMapping("/merchants/{id}/reject")
    public AdminUserView reject(@PathVariable long id) {
        return decide(id, AccountStatus.REJECTED);
    }

    @PutMapping("/users/{id}/status")
    public OkResponse setStatus(@PathVariable long id, @Valid @RequestBody StatusRequest body) {
        find(id);
        users.setStatus(id, body.status());
        if (body.status() != AccountStatus.ACTIVE) refreshTokens.revokeAllForUser(id);
        return new OkResponse(true);
    }

    private AdminUserView decide(long id, AccountStatus outcome) {
        UserAccount merchant = find(id);
        if (merchant.role() != Role.MERCHANT || merchant.status() != AccountStatus.PENDING) {
            throw new AuthException(409, "This merchant application is not pending.");
        }
        users.setStatus(id, outcome);
        return view(find(id));
    }

    private UserAccount find(long id) {
        return users.findById(id).orElseThrow(() -> new AuthException(404, "User not found."));
    }

    private static AdminUserView view(UserAccount u) {
        return new AdminUserView(u.id(), u.fullName(), u.email(), u.role().name(), u.status().name(), u.businessName());
    }
}
