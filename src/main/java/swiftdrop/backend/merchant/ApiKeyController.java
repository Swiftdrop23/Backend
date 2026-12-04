package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.merchant.registration.MerchantRegistrationService;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/merchant/credentials")
public class ApiKeyController {

    public record CreateRequest(@NotNull Long merchantId) {}

    public record CredentialView(Long id, String clientId, boolean active, Instant createdAt) {}

    private final ApiKeyService service;
    private final MerchantRegistrationService registrationService;

    public ApiKeyController(ApiKeyService service, MerchantRegistrationService registrationService) {
        this.service = service;
        this.registrationService = registrationService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiKeyService.GeneratedCredential create(@Valid @RequestBody CreateRequest request) {
        // Admin approve karapu merchant kenekta witharai API key hadanna puluwan (Member 4)
        if (!registrationService.canUseMerchantApi(request.merchantId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Merchant account is not approved yet");
        }
        return service.generate(request.merchantId());
    }

    @GetMapping
    public List<CredentialView> list(@RequestParam Long merchantId) {
        return service.listForMerchant(merchantId).stream()
                .map(c -> new CredentialView(c.getId(), c.getClientId(), c.isActive(), c.getCreatedAt()))
                .toList();
    }

    @DeleteMapping("/{id}")
    public void revoke(@PathVariable Long id) {
        if (!service.revoke(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        }
    }
}