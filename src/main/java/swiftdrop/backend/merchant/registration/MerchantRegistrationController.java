package swiftdrop.backend.merchant.registration;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth/register")
public class MerchantRegistrationController {

    private final MerchantRegistrationService service;

    public MerchantRegistrationController(MerchantRegistrationService service) {
        this.service = service;
    }

    // Frontend: registerMerchant() -> POST {VITE_API_URL}/auth/register/merchant
    @PostMapping("/merchant")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@RequestBody(required = false) MerchantRegistrationService.RegisterMerchantRequest request) {
        Merchant merchant = service.register(request);
        return Map.of(
                "ok", true,
                "id", String.valueOf(merchant.getId()),
                "status", merchant.getStatus().name());
    }
}
