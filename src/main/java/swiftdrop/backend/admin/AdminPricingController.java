package swiftdrop.backend.admin;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminPricingController {
    private final AdminPricingStore store;
    private final AdminSessionGuard guard;

    public AdminPricingController(AdminPricingStore store, AdminSessionGuard guard) {
        this.store = store; this.guard = guard;
    }

    public record ZoneRequest(@NotBlank @Size(max = 120) String name,
                              @NotEmpty @Size(max = 100) List<@NotBlank @Size(max = 120) String> areas,
                              boolean active) {}
    public record RuleRequest(@NotNull Long zoneId,
                              @NotBlank @Pattern(regexp = "Small|Medium|Large") String size,
                              @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal baseFee,
                              @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal perKg) {}

    @GetMapping("/zones")
    public List<AdminPricingStore.ZoneRow> zones(HttpServletRequest request) {
        guard.requireAdmin(request); return store.zones();
    }

    @PostMapping("/zones")
    public ResponseEntity<?> createZone(HttpServletRequest request, @Valid @RequestBody ZoneRequest body) {
        guard.requireAdmin(request);
        try {
            var saved = store.insertZone(clean(body.name()), cleanAreas(body.areas()), body.active());
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (DataIntegrityViolationException duplicate) { return conflict("A zone with this name already exists."); }
    }

    @PutMapping("/zones/{id}")
    public ResponseEntity<?> updateZone(HttpServletRequest request, @PathVariable long id, @Valid @RequestBody ZoneRequest body) {
        guard.requireAdmin(request);
        try {
            var saved = store.updateZone(id, clean(body.name()), cleanAreas(body.areas()), body.active());
            return saved == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(saved);
        } catch (DataIntegrityViolationException duplicate) { return conflict("A zone with this name already exists."); }
    }

    @GetMapping("/pricing-rules")
    public List<AdminPricingStore.RuleRow> rules(HttpServletRequest request) {
        guard.requireAdmin(request); return store.rules();
    }

    @PostMapping("/pricing-rules")
    public ResponseEntity<?> createRule(HttpServletRequest request, @Valid @RequestBody RuleRequest body) {
        guard.requireAdmin(request);
        try {
            var saved = store.insertRule(body.zoneId(), body.size(), body.baseFee(), body.perKg());
            return saved == null ? ResponseEntity.badRequest().body(Map.of("message", "Select an active zone."))
                    : ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (DataIntegrityViolationException duplicate) { return conflict("A pricing rule for this zone and parcel size already exists."); }
    }

    @PutMapping("/pricing-rules/{id}")
    public ResponseEntity<?> updateRule(HttpServletRequest request, @PathVariable long id, @Valid @RequestBody RuleRequest body) {
        guard.requireAdmin(request);
        try {
            var saved = store.updateRule(id, body.zoneId(), body.size(), body.baseFee(), body.perKg());
            return saved == null ? ResponseEntity.badRequest().body(Map.of("message", "Pricing rule or active zone was not found."))
                    : ResponseEntity.ok(saved);
        } catch (DataIntegrityViolationException duplicate) { return conflict("A pricing rule for this zone and parcel size already exists."); }
    }

    @GetMapping("/reports")
    public List<AdminPricingStore.ReportRow> report(HttpServletRequest request,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "All") String status) {
        guard.requireAdmin(request);
        if (!List.of("All", "Delivered", "Failed").contains(status)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status filter.");
        LocalDate end = to == null ? LocalDate.now() : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        if (start.isAfter(end) || end.isAfter(LocalDate.now().plusDays(1)) || start.isBefore(end.minusYears(2))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Report date range is invalid.");
        }
        return store.report(start, end, status);
    }

    @GetMapping("/reports/summary")
    public AdminPricingStore.Summary summary(HttpServletRequest request) {
        guard.requireAdmin(request); return store.summary();
    }

    private List<String> cleanAreas(List<String> areas) {
        List<String> clean = areas.stream().map(String::trim).filter(value -> !value.isEmpty()).distinct().toList();
        if (clean.isEmpty() || clean.size() != areas.size()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter distinct non-empty covered areas.");
        return clean;
    }
    private String clean(String value) { return value.trim(); }
    private ResponseEntity<Map<String, String>> conflict(String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }
}
