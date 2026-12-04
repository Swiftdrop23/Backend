package swiftdrop.backend.livelocation;

import org.slf4j.Logger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;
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
 * Member 10: recipient updates are now sent by EMAIL (the sender gives the recipient's email when ticking the
 * updates). The older SMS path below is kept only for alerts saved without an email, and is just logged
 * unless an SMS relay is configured.
 *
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

    public record Settings(boolean pickedUp, boolean outForDelivery, boolean delivered, String email) {
        public Settings(boolean pickedUp, boolean outForDelivery, boolean delivered) {
            this(pickedUp, outForDelivery, delivered, null);
        }
    }

    public record SentAlert(String status, String message, String result, Instant createdAt) {}

    public record View(Settings settings, String recipientPhone, List<SentAlert> sent) {}

    private final JdbcTemplate jdbc;
    private final RestClient relay;
    private final String token;
    private final ObjectProvider<JavaMailSender> mail;
    private final String mailFrom;
    private final String publicUrl;

    public RecipientAlerts(JdbcTemplate jdbc, String relayUrl, String token) {
        this(jdbc, relayUrl, token, null, "", "http://localhost:5173");
    }

    @Autowired
    public RecipientAlerts(JdbcTemplate jdbc,
                           @Value("${swiftdrop.notifications.relay-url:}") String relayUrl,
                           @Value("${swiftdrop.notifications.relay-token:}") String token,
                           ObjectProvider<JavaMailSender> mail,
                           @Value("${spring.mail.username:}") String mailFrom,
                           @Value("${swiftdrop.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
        this.publicUrl = publicUrl == null || publicUrl.isBlank() ? "http://localhost:5173" : publicUrl.trim().replaceAll("/+$", "");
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
        String email = settings.email() == null || settings.email().isBlank() ? null : settings.email().trim();
        if (email != null && (email.length() > 254 || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid recipient email.");
        }
        jdbc.update("""
                INSERT INTO recipient_alerts (parcel_id, picked_up, out_for_delivery, delivered, recipient_email, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (parcel_id) DO UPDATE SET picked_up = EXCLUDED.picked_up,
                    out_for_delivery = EXCLUDED.out_for_delivery, delivered = EXCLUDED.delivered,
                    recipient_email = COALESCE(EXCLUDED.recipient_email, recipient_alerts.recipient_email), updated_at = now()
                """, parcelId, settings.pickedUp(), settings.outForDelivery(), settings.delivered(), email);
    }

    public View view(long parcelId) {
        Settings settings = jdbc.query("SELECT picked_up, out_for_delivery, delivered, recipient_email FROM recipient_alerts WHERE parcel_id = ?",
                (rs, row) -> new Settings(rs.getBoolean("picked_up"), rs.getBoolean("out_for_delivery"), rs.getBoolean("delivered"),
                        rs.getString("recipient_email")),
                parcelId).stream().findFirst().orElse(new Settings(false, false, false));
        String phone = jdbc.queryForList("SELECT recipient_phone FROM parcel_confirmations WHERE parcel_id = ?", String.class, parcelId)
                .stream().findFirst().orElse(null);
        List<SentAlert> sent = jdbc.query("""
                SELECT status, message, result, created_at FROM recipient_notifications WHERE parcel_id = ? ORDER BY id
                """, (rs, row) -> new SentAlert(rs.getString("status"), rs.getString("message"), rs.getString("result"),
                rs.getTimestamp("created_at").toInstant()), parcelId);
        return new View(settings, mask(phone), sent);
    }

    /** Runs after the status change is committed, so a slow mail server never blocks the courier. */
    @TransactionalEventListener(fallbackExecution = true)
    public void onStatusChanged(ParcelStatusChanged event) {
        try {
            String status = event.newStatus();
            String column = column(status);
            if (column == null || event.parcelId() == null) return;
            Optional<Map<String, Object>> emailRow = jdbc.queryForList("""
                    SELECT a.recipient_email, c.recipient_name, u.full_name AS sender_name
                    FROM recipient_alerts a
                    LEFT JOIN parcel_confirmations c ON c.parcel_id = a.parcel_id
                    LEFT JOIN delivery_quotes q ON q.id = c.quote_id
                    LEFT JOIN users u ON u.id::text = q.customer_id
                    WHERE a.parcel_id = ? AND a.recipient_email IS NOT NULL AND a.""" + column, event.parcelId())
                    .stream().filter(r -> r.get("recipient_email") != null).findFirst();
            if (emailRow.isPresent()) {
                sendEmailAlert(event, status, emailRow.get());
                return;
            }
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

    private void sendEmailAlert(ParcelStatusChanged event, String status, Map<String, Object> row) {
        String to = String.valueOf(row.get("recipient_email"));
        Object sender = row.get("sender_name");
        Object name = row.get("recipient_name");
        String message = message(status, event.trackingNo(), sender == null ? null : String.valueOf(sender));
        int inserted = jdbc.update("""
                INSERT INTO recipient_notifications (parcel_id, tracking_number, email, status, message, result)
                VALUES (?, ?, ?, ?, ?, 'LOGGED') ON CONFLICT (parcel_id, status) DO NOTHING
                """, event.parcelId(), event.trackingNo(), to, status, message);
        if (inserted == 0) return;
        String result = sendEmail(to, name == null ? null : String.valueOf(name), event.trackingNo(), status, message);
        jdbc.update("UPDATE recipient_notifications SET result = ? WHERE parcel_id = ? AND status = ?",
                result, event.parcelId(), status);
    }

    private String sendEmail(String to, String name, String trackingNumber, String status, String message) {
        JavaMailSender sender = mail == null ? null : mail.getIfAvailable();
        String subject = subject(status, trackingNumber);
        if (sender == null || mailFrom.isEmpty()) {
            log.info("Recipient email (demo, no mail account configured) for {}: {}", trackingNumber, subject);
            return "LOGGED";
        }
        try {
            var mime = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, "UTF-8");
            helper.setFrom(mailFrom);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(emailHtml(name, message.replaceFirst("^SwiftDrop: ", ""), trackingNumber, publicUrl), true);
            sender.send(mime);
            return "SENT";
        } catch (Exception ex) {
            log.warn("Recipient email for {} could not be sent: {}", trackingNumber, ex.getClass().getSimpleName());
            return "FAILED";
        }
    }

    static String subject(String status, String trackingNumber) {
        return switch (status == null ? "" : status) {
            case "PICKED_UP" -> "Your parcel " + trackingNumber + " is on its way";
            case "OUT_FOR_DELIVERY" -> "Your parcel " + trackingNumber + " is out for delivery today";
            case "DELIVERED" -> "Your parcel " + trackingNumber + " was delivered";
            default -> "Update on your parcel " + trackingNumber;
        };
    }

    static String emailHtml(String name, String text, String trackingNumber, String publicUrl) {
        String esc = HtmlUtils.htmlEscape(text);
        String hi = HtmlUtils.htmlEscape(name == null || name.isBlank() ? "there" : name);
        String link = HtmlUtils.htmlEscape(publicUrl + "/track/" + trackingNumber);
        return """
                <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#101828">
                  <div style="background:#0f172a;color:#fff;padding:16px 20px;border-radius:12px 12px 0 0;font-weight:700">SwiftDrop<span style="color:#f97316">.</span></div>
                  <div style="border:1px solid #e4e7ec;border-top:0;padding:20px;border-radius:0 0 12px 12px">
                    <p style="margin:0 0 8px">Hi %s,</p>
                    <p style="margin:0 0 16px;color:#475467">%s</p>
                    <a href="%s" style="display:inline-block;background:#f97316;color:#fff;text-decoration:none;padding:10px 18px;border-radius:10px;font-weight:700">Track your parcel</a>
                    <p style="margin:20px 0 0;font-size:12px;color:#98a2b3">The sender asked SwiftDrop to keep you updated about this parcel.</p>
                  </div>
                </div>
                """.formatted(hi, esc, link);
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
