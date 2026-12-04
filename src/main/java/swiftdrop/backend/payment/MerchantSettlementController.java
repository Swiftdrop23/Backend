package swiftdrop.backend.payment;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.math.BigDecimal;

/** Settlements with merchants: the merchant's own view, and the admin page that pays them out. */
@RestController
public class MerchantSettlementController {

    /** The payout the admin reviewed, so an order that became ready meanwhile is never settled unseen. */
    public record SettleRequest(BigDecimal payout) {}

    private final MerchantSettlementService settlements;

    public MerchantSettlementController(MerchantSettlementService settlements) {
        this.settlements = settlements;
    }

    @GetMapping("/api/merchant/settlements")
    public MerchantSettlementService.MerchantView mine(HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.MERCHANT);
        if (user.merchantId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is not linked to a merchant.");
        }
        return settlements.forMerchant(user.merchantId());
    }

    @GetMapping("/api/admin/settlements")
    public MerchantSettlementService.AdminView overview(HttpServletRequest request) {
        CurrentUser.requireRole(request, Role.ADMIN);
        return settlements.forAdmin();
    }

    @PostMapping("/api/admin/settlements/{merchantId}")
    public MerchantSettlementService.Settlement settle(HttpServletRequest request, @PathVariable long merchantId,
                                                       @RequestBody SettleRequest body) {
        AuthUser user = CurrentUser.requireRole(request, Role.ADMIN);
        return settlements.settle(merchantId, body == null ? null : body.payout(), user.id());
    }
}
