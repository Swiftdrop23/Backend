package swiftdrop.backend.notification;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.admin.AdminSessionGuard;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@Profile("!worker")
@RequestMapping("/api")
public class WebhookController {
    public record Endpoint(@NotBlank @Size(max = 2048) String endpoint) {}
    public record Queued(UUID id) {}

    private final WebhookService webhooks;
    private final AdminSessionGuard admin;

    public WebhookController(WebhookService webhooks, AdminSessionGuard admin) {
        this.webhooks = webhooks;
        this.admin = admin;
    }

    @GetMapping("/merchant/webhooks")
    public Endpoint endpoint(HttpServletRequest request) {
        return new Endpoint(webhooks.endpoint(merchant(request)));
    }

    @PutMapping("/merchant/webhooks")
    public Endpoint save(@Valid @RequestBody Endpoint endpoint, HttpServletRequest request) {
        return new Endpoint(webhooks.saveEndpoint(merchant(request), endpoint.endpoint()));
    }

    @PostMapping("/merchant/webhooks/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Queued test(HttpServletRequest request) {
        return new Queued(webhooks.queueTest(merchant(request)));
    }

    @GetMapping("/merchant/webhooks/deliveries")
    public List<WebhookService.Delivery> deliveries(HttpServletRequest request) {
        return webhooks.list(merchant(request));
    }

    @GetMapping("/merchant/webhooks/deliveries/{id}")
    public WebhookService.Details details(@PathVariable UUID id, HttpServletRequest request) {
        return webhooks.details(merchant(request), id);
    }

    @PostMapping("/merchant/webhooks/deliveries/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void retry(@PathVariable UUID id, HttpServletRequest request) {
        webhooks.retry(merchant(request), id);
    }

    @GetMapping("/admin/failed-webhooks")
    public List<WebhookService.FailedDelivery> failed(HttpServletRequest request) {
        admin.requireAdmin(request);
        return webhooks.failed();
    }

    @PostMapping("/admin/failed-webhooks/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void retryFailed(@PathVariable UUID id, HttpServletRequest request) {
        admin.requireAdmin(request);
        webhooks.retryFailed(id);
    }

    @DeleteMapping("/admin/failed-webhooks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@PathVariable UUID id, HttpServletRequest request) {
        admin.requireAdmin(request);
        webhooks.discard(id);
    }

    private String merchant(HttpServletRequest request) {
        Principal principal = request.getUserPrincipal();
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Merchant login required.");
        if (!request.isUserInRole("MERCHANT")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Merchant role required.");
        }
        return principal.getName();
    }
}
