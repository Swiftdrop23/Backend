package swiftdrop.backend.payment;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.util.List;

/** Courier side of payments: what to collect, confirming cash, and the cash in hand. */
@RestController
@RequestMapping("/api/v1/courier")
public class CourierPaymentController {

    private final PaymentService payments;

    public CourierPaymentController(PaymentService payments) {
        this.payments = payments;
    }

    /** Payments of the parcels on the courier's list (cash to collect, or already paid online). */
    @GetMapping("/payments")
    public List<PaymentService.DuePayment> due(HttpServletRequest request) {
        return payments.due(courierId(request));
    }

    @PostMapping("/payments/{paymentId}/collect")
    public PaymentService.DuePayment collect(HttpServletRequest request, @PathVariable long paymentId) {
        return payments.collect(courierId(request), paymentId);
    }

    @GetMapping("/cash")
    public PaymentService.CourierCash cash(HttpServletRequest request) {
        return payments.courierCash(courierId(request));
    }

    private long courierId(HttpServletRequest request) {
        return payments.courierId(CurrentUser.requireRole(request, Role.COURIER).id());
    }
}
