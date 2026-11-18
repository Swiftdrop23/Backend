package swiftdrop.backend.merchant.registration;

import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/merchants")
public class MerchantAdminController {

    // TODO(Member 1): replace with the signed-in admin's name once JWT/RBAC is in place,
    // and restrict this controller to the ADMIN role.
    static final String REVIEWER = "admin";

    public record RejectRequest(String reason) {}

    private final MerchantRegistrationService service;

    public MerchantAdminController(MerchantRegistrationService service) {
        this.service = service;
    }

    // Frontend: listMerchantApplications(status) -> GET /admin/merchants?status=PENDING
    @GetMapping
    public List<MerchantApplicationView> list(@RequestParam(defaultValue = "PENDING") MerchantStatus status) {
        return service.list(status).stream().map(MerchantApplicationView::from).toList();
    }

    // Frontend: approveMerchant(id) -> POST /admin/merchants/{id}/approve
    @PostMapping("/{id}/approve")
    public MerchantApplicationView approve(@PathVariable Long id) {
        return MerchantApplicationView.from(service.approve(id, REVIEWER));
    }

    // Frontend: rejectMerchant(id, reason) -> POST /admin/merchants/{id}/reject  { "reason": "..." }
    @PostMapping("/{id}/reject")
    public MerchantApplicationView reject(@PathVariable Long id, @RequestBody(required = false) RejectRequest body) {
        return MerchantApplicationView.from(service.reject(id, body == null ? null : body.reason(), REVIEWER));
    }
}
