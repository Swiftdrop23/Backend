package swiftdrop.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** The signed-in user's saved addresses (Member 1). Users only ever see their own addresses. */
@RestController
@RequestMapping("/api/auth/me/addresses")
public class AddressController {

    public record AddressRequest(@NotBlank @Size(max = 50) String label,
                                 @NotBlank @Size(max = 500) String address,
                                 @Size(max = 100) String city,
                                 boolean isDefault) {}

    private final AddressStore addresses;
    private final AuthService auth;

    public AddressController(AddressStore addresses, AuthService auth) {
        this.addresses = addresses;
        this.auth = auth;
    }

    @GetMapping
    public List<AddressStore.SavedAddress> list(HttpServletRequest http) {
        return addresses.list(owner(http));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AddressStore.SavedAddress create(@Valid @RequestBody AddressRequest request, HttpServletRequest http) {
        String owner = owner(http);
        if (addresses.list(owner).size() >= 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can save up to 20 addresses.");
        }
        return addresses.create(owner, request.label(), request.address(), request.city(), request.isDefault());
    }

    @PutMapping("/{id}")
    public AddressStore.SavedAddress update(@PathVariable long id, @Valid @RequestBody AddressRequest request,
                                            HttpServletRequest http) {
        return addresses.update(owner(http), id, request.label(), request.address(), request.city(), request.isDefault())
                .orElseThrow(AddressController::notFound);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id, HttpServletRequest http) {
        if (!addresses.delete(owner(http), id)) {
            throw notFound();
        }
        return ResponseEntity.noContent().build();
    }

    private String owner(HttpServletRequest http) {
        return auth.requireStoredUser(CurrentUser.require(http)).id();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found.");
    }
}
