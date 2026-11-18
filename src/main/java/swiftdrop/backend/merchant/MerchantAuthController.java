package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/merchant/auth")
public class MerchantAuthController {

    public record TokenRequest(@NotBlank String clientId, @NotBlank String clientSecret) {}

    private final MerchantTokenService tokenService;

    public MerchantAuthController(MerchantTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @PostMapping("/token")
    public MerchantTokenService.IssuedToken token(@Valid @RequestBody TokenRequest request) {
        return tokenService.issue(request.clientId(), request.clientSecret())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid client credentials"));
    }
}