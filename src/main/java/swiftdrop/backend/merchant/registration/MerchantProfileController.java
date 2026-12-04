package swiftdrop.backend.merchant.registration;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Member 10: the signed-in merchant's own business profile (the Merchant "Profile" page).
 * Business name, registration number and email stay as approved; contact person, phone and address can be edited.
 */
@RestController
@RequestMapping("/api/merchant/profile")
public class MerchantProfileController {

    public record UpdateProfileRequest(String contactName, String phone, String address) {}

    private final MerchantRepository merchants;

    public MerchantProfileController(MerchantRepository merchants) {
        this.merchants = merchants;
    }

    @GetMapping
    public MerchantApplicationView get(HttpServletRequest request) {
        return MerchantApplicationView.from(current(request));
    }

    @PutMapping
    @Transactional
    public MerchantApplicationView update(HttpServletRequest request, @RequestBody(required = false) UpdateProfileRequest body) {
        Merchant merchant = current(request);
        String contactName = clean(body == null ? null : body.contactName());
        String phone = clean(body == null ? null : body.phone()).replaceAll("\\s+", "");
        String address = clean(body == null ? null : body.address());

        Map<String, String> errors = new LinkedHashMap<>();
        if (contactName.isEmpty()) errors.put("contactName", "Contact person is required.");
        else if (contactName.length() > 200) errors.put("contactName", "Contact person must be 200 characters or fewer.");
        if (!phone.matches("0\\d{9}")) errors.put("phone", "Enter a 10-digit phone number starting with 0, e.g. 0771234567.");
        if (address.isEmpty()) errors.put("address", "Business address is required.");
        else if (address.length() > 500) errors.put("address", "Business address must be 500 characters or fewer.");
        if (!errors.isEmpty()) throw MerchantApiException.validation(errors);

        merchant.setContactName(contactName);
        merchant.setPhone(phone);
        merchant.setAddress(address);
        return MerchantApplicationView.from(merchants.save(merchant));
    }

    private Merchant current(HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.MERCHANT);
        if (user.merchantId() == null) {
            throw new MerchantApiException(HttpStatus.FORBIDDEN, "MERCHANT_NOT_LINKED",
                    "This account is not linked to a merchant.", Map.of());
        }
        return merchants.findById(user.merchantId()).orElseThrow(MerchantApiException::notFound);
    }

    /** Same error body as the other merchant endpoints: { code, message, fieldErrors }. */
    @ExceptionHandler(MerchantApiException.class)
    ResponseEntity<Map<String, Object>> error(MerchantApiException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", ex.getCode());
        body.put("message", ex.getMessage());
        body.put("fieldErrors", ex.getFieldErrors());
        return ResponseEntity.status(ex.getStatus()).body(body);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
