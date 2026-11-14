package swiftdrop.backend.auth;

import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.AuthDtos.Address;
import swiftdrop.backend.auth.AuthDtos.AddressRequest;
import swiftdrop.backend.auth.AuthDtos.ChangePasswordRequest;
import swiftdrop.backend.auth.AuthDtos.OkResponse;
import swiftdrop.backend.auth.AuthDtos.ProfileView;
import swiftdrop.backend.auth.AuthDtos.UpdateProfileRequest;
import java.util.List;

/** The signed-in user's own profile, password and saved addresses. Every route needs a valid access token. */
@RestController
@RequestMapping("/api/users/me")
@Profile("!worker")
public class UsersController {
    private final UserRepository users;
    private final AddressRepository addresses;
    private final AuthService auth;
    private final RefreshCookies cookies;

    public UsersController(UserRepository users, AddressRepository addresses, AuthService auth, RefreshCookies cookies) {
        this.users = users;
        this.addresses = addresses;
        this.auth = auth;
        this.cookies = cookies;
    }

    @GetMapping
    public ProfileView me(Authentication authentication) {
        return view(currentUser(authentication));
    }

    @PutMapping
    public ProfileView updateMe(@Valid @RequestBody UpdateProfileRequest body, Authentication authentication) {
        UserAccount user = currentUser(authentication);
        // The email is the login name and is not changed here.
        users.updateProfile(user.id(), body.fullName().trim(), AuthValidation.optionalPhone(body.phone()));
        return view(currentUser(authentication));
    }

    @PutMapping("/password")
    public ResponseEntity<OkResponse> changePassword(@Valid @RequestBody ChangePasswordRequest body, Authentication authentication) {
        AuthService.AuthResult fresh = auth.changePassword(userId(authentication), body.currentPassword(), body.newPassword());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.issue(fresh.refreshToken())).body(new OkResponse(true));
    }

    @GetMapping("/addresses")
    public List<Address> listAddresses(Authentication authentication) {
        return addresses.list(userId(authentication));
    }

    @PostMapping("/addresses")
    public ResponseEntity<Address> addAddress(@Valid @RequestBody AddressRequest body, Authentication authentication) {
        Address saved = addresses.insert(userId(authentication), body.label().trim(), body.address().trim());
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PutMapping("/addresses/{id}")
    public Address updateAddress(@PathVariable long id, @Valid @RequestBody AddressRequest body, Authentication authentication) {
        return addresses.update(userId(authentication), id, body.label().trim(), body.address().trim())
                .orElseThrow(() -> new AuthException(404, "Address not found."));
    }

    @DeleteMapping("/addresses/{id}")
    public OkResponse deleteAddress(@PathVariable long id, Authentication authentication) {
        if (!addresses.delete(userId(authentication), id)) throw new AuthException(404, "Address not found.");
        return new OkResponse(true);
    }

    private UserAccount currentUser(Authentication authentication) {
        return users.findById(userId(authentication)).orElseThrow(() -> new AuthException(401, "Please log in to continue."));
    }

    private static ProfileView view(UserAccount u) {
        return new ProfileView(u.fullName(), u.email(), u.phone() == null ? "" : u.phone());
    }

    static long userId(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken token) {
            try {
                return Long.parseLong(token.getToken().getSubject());
            } catch (NumberFormatException ignored) {
                // fall through to 401
            }
        }
        throw new AuthException(401, "Please log in to continue.");
    }
}
