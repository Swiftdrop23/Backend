package swiftdrop.backend.merchant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.util.HtmlUtils;
import swiftdrop.backend.shared.mail.EmailGateway;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Member 10: emails the shopper of a shop order, in the shop's name: once when the order is placed and again at
 * every status change (booked, picked up, in transit, out for delivery, delivered, failed, cancelled). Every email
 * carries the full delivery progress so far, so the shopper needs no account or "My orders" page.
 *
 * <p>Uses Spring Mail (Gmail SMTP in the demo, MAIL_USERNAME / MAIL_PASSWORD). Without a mail account the
 * email is only logged (result LOGGED). Sending runs in the background after the change is committed.
 */
@Component
public class ShopperEmailNotifications {

    private static final Logger log = LoggerFactory.getLogger(ShopperEmailNotifications.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Colombo"));

    /** The steps shown in every email, in order. ORDERED is the shop order itself (before a parcel exists). */
    static final List<String[]> STEPS = List.of(
            new String[]{"ORDERED", "Order received"},
            new String[]{"CREATED", "Booked with SwiftDrop"},
            new String[]{"PICKED_UP", "Picked up"},
            new String[]{"IN_TRANSIT", "In transit"},
            new String[]{"OUT_FOR_DELIVERY", "Out for delivery"},
            new String[]{"DELIVERED", "Delivered"});

    record Email(String subject, String headline, String detail) {}

    record Step(String label, String time, boolean done, boolean problem) {}

    record HistoryEntry(String status, Instant at) {}

    private final JdbcTemplate jdbc;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String trackBaseUrl;
    private final Executor executor;
    private final EmailGateway gateway;

    @Autowired
    public ShopperEmailNotifications(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail,
                                     @Value("${spring.mail.username:}") String from,
                                     @Value("${swiftdrop.public-url:http://localhost:5173}") String publicUrl,
                                     EmailGateway gateway) {
        this(jdbc, mail, from, publicUrl, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "shopper-email");
            t.setDaemon(true);
            return t;
        }), gateway);
    }

    ShopperEmailNotifications(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail, String from,
                              String publicUrl, Executor executor) {
        this(jdbc, mail, from, publicUrl, executor, null);
    }

    ShopperEmailNotifications(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail, String from,
                              String publicUrl, Executor executor, EmailGateway gateway) {
        this.gateway = gateway;
        this.jdbc = jdbc;
        this.mail = mail;
        this.from = from == null ? "" : from.trim();
        String base = publicUrl == null || publicUrl.isBlank() ? "http://localhost:5173" : publicUrl.trim();
        this.trackBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.executor = executor;
    }

    /** Order confirmation, right after the shop sends the order (no parcel yet, so nothing to track). */
    public void orderReceived(MerchantOrder order) {
        if (order == null || order.getRecipientEmail() == null || order.getRecipientEmail().isBlank()) return;
        executor.execute(() -> {
            try {
                String shop = shopName(order.getMerchantId());
                String ref = text(order.getExternalReference(), order.getTrackingNumber());
                Email email = content("ORDERED", shop, ref);
                List<Step> steps = steps(List.of(), order.getCreatedAt(), "ORDERED");
                String html = html(email, text(order.getRecipientName(), "there"), shop, order.getTrackingNumber(),
                        null, steps);
                send(order.getRecipientEmail().trim(), email.subject(), html, order.getTrackingNumber());
            } catch (RuntimeException ex) {
                log.warn("Order confirmation email for {} could not be sent: {}", order.getTrackingNumber(), ex.getClass().getSimpleName());
            }
        });
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onStatusChanged(ParcelStatusChanged event) {
        try {
            if (event.parcelId() == null || content(event.newStatus(), "", "") == null) return;
            Optional<Map<String, Object>> row = jdbc.queryForList("""
                    SELECT mo.recipient_email, mo.recipient_name, mo.external_reference, mo.created_at, m.business_name
                    FROM merchant_orders mo LEFT JOIN merchants m ON m.id = mo.merchant_id
                    WHERE mo.parcel_id = ? AND mo.recipient_email IS NOT NULL AND mo.recipient_email <> ''
                    """, event.parcelId()).stream().findFirst();
            if (row.isEmpty()) return;
            String to = String.valueOf(row.get().get("recipient_email"));
            String name = text(row.get().get("recipient_name"), "there");
            String shop = text(row.get().get("business_name"), "Your shop");
            String orderRef = text(row.get().get("external_reference"), event.trackingNo());
            Instant orderedAt = instant(row.get().get("created_at"));
            Email email = content(event.newStatus(), shop, orderRef);
            // UNIQUE (parcel_id, status): each email is sent at most once.
            int inserted = jdbc.update("""
                    INSERT INTO shopper_email_notifications (parcel_id, tracking_number, email, status, subject, result)
                    VALUES (?, ?, ?, ?, ?, 'LOGGED') ON CONFLICT (parcel_id, status) DO NOTHING
                    """, event.parcelId(), event.trackingNo(), to, event.newStatus(), email.subject());
            if (inserted == 0) return;
            List<HistoryEntry> history = jdbc.query(
                    "SELECT new_status, changed_at FROM status_history WHERE parcel_id = ? ORDER BY changed_at, id",
                    (rs, i) -> new HistoryEntry(rs.getString("new_status"), rs.getTimestamp("changed_at").toInstant()),
                    event.parcelId());
            List<HistoryEntry> withCurrent = new ArrayList<>(history);
            if (withCurrent.stream().noneMatch(h -> h.status().equals(event.newStatus()))) {
                withCurrent.add(new HistoryEntry(event.newStatus(), event.timestamp() == null ? Instant.now() : event.timestamp()));
            }
            String html = html(email, name, shop, event.trackingNo(), trackBaseUrl,
                    steps(withCurrent, orderedAt, event.newStatus()));
            executor.execute(() -> {
                String result = send(to, email.subject(), html, event.trackingNo());
                jdbc.update("UPDATE shopper_email_notifications SET result = ? WHERE parcel_id = ? AND status = ?",
                        result, event.parcelId(), event.newStatus());
            });
        } catch (RuntimeException ex) {
            log.warn("Shopper email for parcel {} could not be prepared: {}", event.parcelId(), ex.getClass().getSimpleName());
        }
    }

    private String send(String to, String subject, String html, String trackingNumber) {
        if (gateway == null || !gateway.configured()) {
            log.info("Shopper email (demo, no mail account configured) for {}: {}", trackingNumber, subject);
            return "LOGGED";
        }
        String result = gateway.send(to, null, subject, html);
        if (EmailGateway.SENT.equals(result)) {
            log.info("Shopper email sent for {}: {}", trackingNumber, subject);
        } else {
            log.warn("Shopper email for {} could not be sent", trackingNumber);
        }
        return result;
    }

    private String shopName(Long merchantId) {
        if (merchantId == null) return "Your shop";
        return jdbc.queryForList("SELECT business_name FROM merchants WHERE id = ?", String.class, merchantId)
                .stream().findFirst().map(n -> text(n, "Your shop")).orElse("Your shop");
    }

    /** What the shopper is told for each status; null means no email for that status. */
    static Email content(String status, String shop, String orderRef) {
        String s = status == null ? "" : status;
        return switch (s) {
            case "ORDERED" -> new Email(shop + " order " + orderRef + ": order received",
                    "Thanks, we've got your order",
                    shop + " received your order and is packing it. We'll email you again when it ships with SwiftDrop.");
            case "CREATED" -> new Email(shop + " order " + orderRef + ": shipped with SwiftDrop",
                    "Your order is booked for delivery",
                    shop + " packed your order and booked it with SwiftDrop. A courier will collect it soon.");
            case "PICKED_UP" -> new Email(shop + " order " + orderRef + ": picked up by SwiftDrop",
                    "Picked up by SwiftDrop", "A SwiftDrop courier collected your parcel from " + shop + ".");
            case "IN_TRANSIT" -> new Email(shop + " order " + orderRef + ": on the way",
                    "Your parcel is on the way", "Your parcel is moving through the SwiftDrop network.");
            case "OUT_FOR_DELIVERY" -> new Email(shop + " order " + orderRef + ": out for delivery today",
                    "Out for delivery today", "A courier is bringing your parcel to you today. Keep your phone nearby.");
            case "DELIVERED" -> new Email(shop + " order " + orderRef + ": delivered",
                    "Delivered", "Your parcel was delivered. Thank you for shopping with " + shop + "!");
            case "FAILED" -> new Email(shop + " order " + orderRef + ": delivery attempt failed",
                    "We couldn't deliver your parcel", "The courier could not complete the delivery. SwiftDrop will try again or contact you.");
            case "CANCELLED" -> new Email(shop + " order " + orderRef + ": cancelled",
                    "Your order was cancelled", "This delivery was cancelled. Contact " + shop + " if you have questions.");
            default -> null;
        };
    }

    /** The full progress: every step with its time once reached; FAILED / CANCELLED added at the end. */
    static List<Step> steps(List<HistoryEntry> history, Instant orderedAt, String current) {
        List<Step> steps = new ArrayList<>();
        int reached = 0;
        for (int i = 0; i < STEPS.size(); i++) {
            String status = STEPS.get(i)[0];
            if (status.equals("ORDERED") || history.stream().anyMatch(h -> h.status().equals(status))) reached = i;
        }
        for (int i = 0; i < STEPS.size(); i++) {
            String status = STEPS.get(i)[0];
            Instant at = status.equals("ORDERED") ? orderedAt
                    : history.stream().filter(h -> h.status().equals(status)).map(HistoryEntry::at).reduce((a, b) -> b).orElse(null);
            boolean done = i <= reached;
            steps.add(new Step(STEPS.get(i)[1], done && at != null ? TIME.format(at) : "", done, false));
        }
        if ("FAILED".equals(current) || "CANCELLED".equals(current)) {
            Instant at = history.stream().filter(h -> h.status().equals(current)).map(HistoryEntry::at).reduce((a, b) -> b).orElse(null);
            steps.add(new Step("FAILED".equals(current) ? "Delivery attempt failed" : "Cancelled",
                    at == null ? "" : TIME.format(at), true, true));
        }
        return steps;
    }

    static String html(Email email, String name, String shop, String trackingNumber, String trackBaseUrl, List<Step> steps) {
        StringBuilder rows = new StringBuilder();
        for (Step s : steps) {
            String dot = s.problem() ? "#d92d20" : s.done() ? "#f97316" : "#d0d5dd";
            String color = s.done() ? "#101828" : "#98a2b3";
            rows.append("""
                    <tr><td style="width:22px;padding:6px 0;vertical-align:top"><span style="display:inline-block;width:12px;height:12px;border-radius:50%%;background:%s"></span></td>
                    <td style="padding:4px 0;color:%s;font-weight:%s">%s</td>
                    <td style="padding:4px 0;color:#667085;text-align:right;font-size:13px">%s</td></tr>
                    """.formatted(dot, color, s.done() ? "700" : "400", esc(s.label()), esc(s.time())));
        }
        String button = trackBaseUrl == null ? "" : """
                <a href="%s" style="display:inline-block;background:#f97316;color:#fff;text-decoration:none;padding:10px 18px;border-radius:10px;font-weight:700">Track your parcel live</a>
                """.formatted(esc(trackBaseUrl + "/track/" + trackingNumber));
        return """
                <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#101828">
                  <div style="background:#0f172a;color:#fff;padding:16px 20px;border-radius:12px 12px 0 0;font-weight:700">%s <span style="color:#f97316">· delivered by SwiftDrop</span></div>
                  <div style="border:1px solid #e4e7ec;border-top:0;padding:20px;border-radius:0 0 12px 12px">
                    <p style="margin:0 0 8px">Hi %s,</p>
                    <h2 style="margin:0 0 8px;font-size:20px">%s</h2>
                    <p style="margin:0 0 16px;color:#475467">%s</p>
                    <p style="margin:0 0 8px;font-weight:700">Delivery progress</p>
                    <table style="width:100%%;border-collapse:collapse;margin:0 0 16px">%s</table>
                    <p style="margin:0 0 18px">Tracking number: <b>%s</b></p>
                    %s
                    <p style="margin:20px 0 0;font-size:12px;color:#98a2b3">You get these emails because you ordered from %s.</p>
                  </div>
                </div>
                """.formatted(esc(shop), esc(name), esc(email.headline()), esc(email.detail()), rows, esc(trackingNumber),
                button, esc(shop));
    }

    private static Instant instant(Object value) {
        if (value instanceof Timestamp t) return t.toInstant();
        if (value instanceof Instant i) return i;
        if (value instanceof java.time.OffsetDateTime o) return o.toInstant();
        return null;
    }

    private static String esc(String value) { return HtmlUtils.htmlEscape(value == null ? "" : value); }

    private static String text(Object value, String fallback) {
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value).trim();
    }
}
