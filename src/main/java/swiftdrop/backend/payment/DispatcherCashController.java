package swiftdrop.backend.payment;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.math.BigDecimal;

/** Dispatcher side of payments: the cash each courier holds, and receiving it at the office. */
@RestController
@RequestMapping("/api/dispatcher/cash")
public class DispatcherCashController {

    /** The amount the dispatcher counted, so a payment collected meanwhile is never received unseen. */
    public record ReceiveRequest(BigDecimal amount) {}

    private final PaymentService payments;

    public DispatcherCashController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping
    public PaymentService.DispatcherCash overview(HttpServletRequest request) {
        CurrentUser.requireRole(request, Role.DISPATCHER, Role.ADMIN);
        return payments.dispatcherCash();
    }

    @PostMapping("/{courierId}/receive")
    public PaymentService.Receipt receive(HttpServletRequest request, @PathVariable long courierId,
                                          @RequestBody ReceiveRequest body) {
        AuthUser user = CurrentUser.requireRole(request, Role.DISPATCHER, Role.ADMIN);
        return payments.receive(courierId, body == null ? null : body.amount(), user.id());
    }
}
