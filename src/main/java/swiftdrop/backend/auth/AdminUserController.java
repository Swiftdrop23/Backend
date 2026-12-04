package swiftdrop.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Admin user management: list, create staff, disable/enable, change role (Member 1). */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    public record UserSummary(String id, String fullName, String email, String phone, String role,
                              String status, boolean enabled, Instant createdAt) {
        static UserSummary of(UserStore.UserRecord u) {
            return new UserSummary(u.id(), u.fullName(), u.email(), u.phone(), u.role().name(), u.status(),
                    u.enabled(), u.createdAt());
        }
    }

    public record CreateUserRequest(@NotBlank @Size(max = 200) String fullName,
                                    @NotBlank @Email @Size(max = 254) String email,
                                    @Pattern(regexp = AuthController.PHONE_PATTERN, message = "Use a 10-digit phone number starting with 0") String phone,
                                    @NotBlank @Size(max = 128) String password,
                                    @NotBlank String role) {}

    public record RoleRequest(@NotBlank String role) {}

    public record StatusRequest(@NotNull Boolean enabled) {}

    private static final Logger log = LoggerFactory.getLogger(AdminUserController.class);

    private final UserStore users;
    private final TokenStore tokens;
    private final AuthService auth;

    public AdminUserController(UserStore users, TokenStore tokens, AuthService auth) {
        this.users = users;
        this.tokens = tokens;
        this.auth = auth;
    }

    @GetMapping
    public List<UserSummary> list(@RequestParam(required = false) String role,
                                  @RequestParam(required = false) String q, HttpServletRequest http) {
        CurrentUser.requireRole(http, Role.ADMIN);
        Role filter = role == null || role.isBlank() ? null : parseRole(role);
        List<UserStore.UserRecord> found = new ArrayList<>(users.search(filter, q));
        // Member 10: merchant accounts are stored in the merchants table; show them too (read-only here).
        if (filter == null || filter == Role.MERCHANT) {
            List<UserStore.UserRecord> merchants = users.searchMerchants(q);
            if (merchants != null) found.addAll(merchants);
            found.sort(Comparator.comparing(UserStore.UserRecord::createdAt,
                    Comparator.nullsLast(Comparator.reverseOrder())));
        }
        return found.stream().map(UserSummary::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserSummary create(@Valid @RequestBody CreateUserRequest request, HttpServletRequest http) {
        CurrentUser.requireRole(http, Role.ADMIN);
        return UserSummary.of(auth.createUser(request.fullName(), request.email(), request.phone(),
                request.password(), parseRole(request.role())));
    }

    @PatchMapping("/{id}/role")
    public UserSummary changeRole(@PathVariable String id, @Valid @RequestBody RoleRequest request, HttpServletRequest http) {
        AuthUser admin = CurrentUser.requireRole(http, Role.ADMIN);
        Role role = parseRole(request.role());
        if (role == Role.MERCHANT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Merchant accounts are created through merchant registration.");
        }
        if (admin.id().equals(id) && role != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot remove your own admin role.");
        }
        if (!users.setRole(id, role)) {
            throw notFound();
        }
        tokens.revokeAllFor(id);
        log.info("Admin {} changed the role of user {} to {}", admin.id(), id, role);
        return UserSummary.of(users.findById(id).orElseThrow(AdminUserController::notFound));
    }

    @PatchMapping("/{id}/status")
    public UserSummary changeStatus(@PathVariable String id, @Valid @RequestBody StatusRequest request, HttpServletRequest http) {
        AuthUser admin = CurrentUser.requireRole(http, Role.ADMIN);
        if (admin.id().equals(id) && !request.enabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot disable your own account.");
        }
        if (!users.setEnabled(id, request.enabled())) {
            throw notFound();
        }
        if (!request.enabled()) {
            tokens.revokeAllFor(id);
        }
        log.info("Admin {} {} user {}", admin.id(), request.enabled() ? "enabled" : "disabled", id);
        return UserSummary.of(users.findById(id).orElseThrow(AdminUserController::notFound));
    }

    private static Role parseRole(String value) {
        Role role = Role.parse(value);
        if (role == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown role. Use CUSTOMER, COURIER, DISPATCHER or ADMIN.");
        }
        return role;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
    }
}
