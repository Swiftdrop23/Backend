package swiftdrop.backend.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@Profile("!worker")
@RequestMapping("/api/customer/notifications")
public class NotificationController {
    public record Preferences(@NotNull Boolean email, @NotNull Boolean sms, @NotNull Boolean pickedUp,
                              @NotNull Boolean outForDelivery, @NotNull Boolean delivered, @NotNull Boolean failed) {}
    public record Notification(long id, String trackingNumber, String status, OffsetDateTime createdAt, boolean read) {}

    private final JdbcTemplate jdbc;
    private final CustomerIdentityProvider identity;

    public NotificationController(JdbcTemplate jdbc, CustomerIdentityProvider identity) {
        this.jdbc = jdbc;
        this.identity = identity;
    }

    @GetMapping
    public List<Notification> list() {
        return jdbc.query("""
                SELECT id, tracking_number, status, created_at, read_at IS NOT NULL AS read
                FROM customer_notifications WHERE customer_id = ? ORDER BY id DESC LIMIT 100
                """, (row, index) -> new Notification(row.getLong("id"), row.getString("tracking_number"),
                row.getString("status"), row.getObject("created_at", OffsetDateTime.class), row.getBoolean("read")),
                customer());
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readAll() {
        jdbc.update("UPDATE customer_notifications SET read_at = now() WHERE customer_id = ? AND read_at IS NULL",
                customer());
    }

    @GetMapping("/settings")
    public Preferences settings() {
        return jdbc.query("""
                SELECT email, sms, picked_up, out_for_delivery, delivered, failed
                FROM notification_preferences WHERE customer_id = ?
                """, (row, index) -> new Preferences(row.getBoolean("email"), row.getBoolean("sms"),
                row.getBoolean("picked_up"), row.getBoolean("out_for_delivery"), row.getBoolean("delivered"),
                row.getBoolean("failed")), customer()).stream().findFirst()
                .orElse(new Preferences(true, false, true, true, true, true));
    }

    @PutMapping("/settings")
    public Preferences save(@Valid @RequestBody Preferences values) {
        jdbc.update("""
                INSERT INTO notification_preferences (customer_id, email, sms, picked_up, out_for_delivery, delivered, failed)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (customer_id) DO UPDATE SET email = EXCLUDED.email, sms = EXCLUDED.sms,
                    picked_up = EXCLUDED.picked_up, out_for_delivery = EXCLUDED.out_for_delivery,
                    delivered = EXCLUDED.delivered, failed = EXCLUDED.failed
                """, customer(), values.email(), values.sms(), values.pickedUp(),
                values.outForDelivery(), values.delivered(), values.failed());
        return values;
    }

    private String customer() {
        return switch (identity.currentCustomer()) {
            case CustomerIdentityProvider.Authenticated customer -> customer.customerId();
            case CustomerIdentityProvider.Unauthenticated ignored ->
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer login required.");
            case CustomerIdentityProvider.Unavailable ignored ->
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Customer authentication is unavailable.");
        };
    }
}
