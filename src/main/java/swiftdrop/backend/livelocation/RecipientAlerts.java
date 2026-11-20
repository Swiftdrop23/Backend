package swiftdrop.backend.livelocation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Optional SMS alerts to the recipient. The sender ticks which updates the recipient should get
 * (picked up, out for delivery, delivered) when creating the delivery; nothing is sent otherwise.
 *
 * <p>Messages go through the team's notification relay (swiftdrop.notifications.relay-url, an SMS
 * gateway bridge). Without a relay the alert is only logged (result LOGGED), so the demo works
 * without paid SMS credits.
 */
@Component
public class RecipientAlerts {

    private static final Logger log = LoggerFactory.getLogger(RecipientAlerts.class);

    public record Settings(boolean pickedUp, boolean outForDelivery, boolean delivered) {}

    public record SentAlert(String status, String message, String result, Instant createdAt) {}

    public record View(Settings settings, String recipientPhone, List<SentAlert> sent) {}

    private final JdbcTemplate jdbc;
    private final RestClient relay;
    private final String token;

    public RecipientAlerts(JdbcTemplate jdbc,
                           @Value("${swiftdrop.notifications.relay-url:}") String relayUrl,
                           @Value("${swiftdrop.notifications.relay-token:}") String token) {
        this.jdbc = jdbc;
        this.token = token == null ? "" : token.trim();
        if (relayUrl == null || relayUrl.isBlank() || !relayUrl.trim().toLowerCase().startsWith("https://")) {
            this.relay = null;
        } else {
            SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
            timeouts.setConnectTimeout(Duration.ofSeconds(3));
            timeouts.setReadTimeout(Duration.ofSeconds(5));
            this.relay = RestClient.builder().baseUrl(relayUrl.trim()).requestFactory(timeouts).build();
        }
    }

    public void save(long parcelId, Settings settings) {
        jdbc.update("""
                INSERT INTO recipient_alerts (parcel_id, picked_up, out_for_delivery, delivered, updated_at)
                VALUES (?, ?, ?, ?, now())
                ON CONFLICT (parcel_id) DO UPDATE SET picked_up = EXCLUDED.picked_up,
                    out_for_delivery = EXCLUDED.out_for_delivery, delivered = EXCLUDED.delivered, updated_at = now()
                """, parcelId, settings.pickedUp(), settings.outForDelivery(), settings.delivered());
    }

    public View view(long parcelId) {
        Settings settings = jdbc.query("SELECT picked_up, out_for_delivery, delivered FROM recipient_alerts WHERE parcel_id = ?",
                (rs, row) -> new Settings(rs.getBoolean("picked_up"), rs.getBoolean("out_for_delivery"), rs.getBoolean("delivered")),
                parcelId).stream().findFirst().orElse(new Settings(false, false, false));
        String phone = jdbc.queryForList("SELECT recipient_phone FROM parcel_confirmations WHERE parcel_id = ?", String.class, parcelId)
                .stream().findFirst().orElse(null);
        List<SentAlert> sent = jdbc.query("""
                SELECT status, message, result, created_at FROM recipient_notifications WHERE parcel_id = ? ORDER BY id
                """, (rs, row) -> new SentAlert(rs.getString("status"), rs.getString("message"), rs.getString("result"),
                rs.getTimestamp("created_at").toInstant()), parcelId);
        return new View(settings, mask(phone), sent);
    }

    /** Runs after the status change is committed, so a slow SMS gateway never blocks the courier. */
    @TransactionalEventListener(fallbackExecution = true)
    public void onStatusChanged(ParcelStatusChanged event) {
        try {
            String status = event.newStatus();
            String column = column(status);
            if (column == null || event.parcelId() == null) return;
            Optional<Map<String, Object>> row = jdbc.queryForList("""
                    SELECT c.recipient_phone, c.recipient_name, u.full_name AS sender_name
                    FROM recipient_alerts a
                    JOIN parcel_confirmations c ON c.parcel_id = a.parcel_id
                    LEFT JOIN delivery_quotes q ON q.id = c.quote_id
                    LEFT JOIN users u ON u.id::text = q.customer_id
                    WHERE a.parcel_id = ? AND a.""" + column, event.parcelId()).stream().findFirst();
            if (row.isEmpty()) return;
            String phone = String.valueOf(row.get().get("recipient_phone"));
            Object sender = row.get().get("sender_name");
            String message = message(status, event.trackingNo(), sender == null ? null : String.valueOf(sender));
            // UNIQUE (parcel_id, status): each alert is sent at most once.
            int inserted = jdbc.update("""
                    INSERT INTO recipient_notifications (parcel_id, tracking_number, phone, status, message, result)
                    VALUES (?, ?, ?, ?, ?, 'LOGGED') ON CONFLICT (parcel_id, status) DO NOTHING
                    """, event.parcelId(), event.trackingNo(), phone, status, message);
            if (inserted == 0) return;
            String result = send(phone, event.trackingNo(), status, message);
            jdbc.update("UPDATE recipient_notifications SET result = ? WHERE parcel_id = ? AND status = ?",
                    result, event.parcelId(), status);
        } catch (RuntimeException ex) {
            log.warn("Recipient alert for parcel {} could not be prepared: {}", event.parcelId(), ex.getClass().getSimpleName());
        }
    }

    private String send(String phone, String trackingNumber, String status, String message) {
        if (relay == null) {
            log.info("Recipient SMS (demo, no gateway configured) for {}: {}", trackingNumber, message);
            return "LOGGED";
        }
        try {
            relay.post().contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> { if (!token.isEmpty()) h.setBearerAuth(token); })
                    .header("Idempotency-Key", "recipient-" + trackingNumber + "-" + status)
                    .body(Map.of("channel", "sms", "to", phone, "trackingNumber", trackingNumber,
                            "status", status, "message", message))
                    .retrieve().toBodilessEntity();
            return "SENT";
        } catch (RuntimeException ex) {
            log.warn("Recipient SMS relay failed for {}", trackingNumber);
            return "FAILED";
        }
    }

    static String column(String status) {
        return switch (status == null ? "" : status) {
            case "PICKED_UP" -> "picked_up";
            case "OUT_FOR_DELIVERY" -> "out_for_delivery";
            case "DELIVERED" -> "delivered";
            default -> null;
        };
    }

    static String message(String status, String trackingNumber, String senderName) {
        String from = senderName == null || senderName.isBlank() ? "" : " from " + senderName;
        return switch (status) {
            case "PICKED_UP" -> "SwiftDrop: A parcel" + from + " for you (" + trackingNumber + ") has been picked up and is on its way.";
            case "OUT_FOR_DELIVERY" -> "SwiftDrop: Your parcel " + trackingNumber + from + " is out for delivery today.";
            case "DELIVERED" -> "SwiftDrop: Your parcel " + trackingNumber + from + " has been delivered. Thank you!";
            default -> "SwiftDrop: Parcel " + trackingNumber + " was updated.";
        };
    }

    /** 0771234567 -> 077*****67 (shown to the sender only). */
    static String mask(String phone) {
        if (phone == null) return null;
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() < 6) return digits;
        return digits.substring(0, 3) + "*".repeat(digits.length() - 5) + digits.substring(digits.length() - 2);
    }
}
