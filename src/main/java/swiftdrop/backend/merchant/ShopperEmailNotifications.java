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
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import jakarta.mail.internet.MimeMessage;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Member 10: emails the shopper of a shop order at every status change (booked, picked up, in transit,
 * out for delivery, delivered, failed, cancelled), in the shop's name.
 *
 * <p>Uses Spring Mail (Gmail SMTP in the demo, MAIL_USERNAME / MAIL_PASSWORD). Without a mail account the
 * email is only logged (result LOGGED), so the app and tests work without one. Sending runs in the
 * background after the status change is committed, so a slow mail server never blocks the courier.
 */
@Component
public class ShopperEmailNotifications {

    private static final Logger log = LoggerFactory.getLogger(ShopperEmailNotifications.class);

    record Email(String subject, String headline, String detail) {}

    private final JdbcTemplate jdbc;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String trackBaseUrl;
    private final Executor executor;

    @Autowired
    public ShopperEmailNotifications(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail,
                                     @Value("${spring.mail.username:}") String from,
                                     @Value("${swiftdrop.public-url:http://localhost:5173}") String publicUrl) {
        this(jdbc, mail, from, publicUrl, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "shopper-email");
            t.setDaemon(true);
            return t;
        }));
    }

    ShopperEmailNotifications(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail, String from,
                              String publicUrl, Executor executor) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.from = from == null ? "" : from.trim();
        String base = publicUrl == null || publicUrl.isBlank() ? "http://localhost:5173" : publicUrl.trim();
        this.trackBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.executor = executor;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onStatusChanged(ParcelStatusChanged event) {
        try {
            if (event.parcelId() == null || content(event.newStatus(), "", "") == null) return;
            Optional<Map<String, Object>> row = jdbc.queryForList("""
                    SELECT mo.recipient_email, mo.recipient_name, mo.external_reference, m.business_name
                    FROM merchant_orders mo LEFT JOIN merchants m ON m.id = mo.merchant_id
                    WHERE mo.parcel_id = ? AND mo.recipient_email IS NOT NULL AND mo.recipient_email <> ''
                    """, event.parcelId()).stream().findFirst();
            if (row.isEmpty()) return;
            String to = String.valueOf(row.get().get("recipient_email"));
            String name = text(row.get().get("recipient_name"), "there");
            String shop = text(row.get().get("business_name"), "Your shop");
            String orderRef = text(row.get().get("external_reference"), event.trackingNo());
            Email email = content(event.newStatus(), shop, orderRef);
            // UNIQUE (parcel_id, status): each email is sent at most once.
            int inserted = jdbc.update("""
                    INSERT INTO shopper_email_notifications (parcel_id, tracking_number, email, status, subject, result)
                    VALUES (?, ?, ?, ?, ?, 'LOGGED') ON CONFLICT (parcel_id, status) DO NOTHING
                    """, event.parcelId(), event.trackingNo(), to, event.newStatus(), email.subject());
            if (inserted == 0) return;
            String html = html(email, name, shop, event.trackingNo(), trackBaseUrl);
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
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || from.isEmpty()) {
            log.info("Shopper email (demo, no mail account configured) for {}: {}", trackingNumber, subject);
            return "LOGGED";
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(html, true);
            sender.send(message);
            return "SENT";
        } catch (Exception ex) {
            log.warn("Shopper email for {} could not be sent: {}", trackingNumber, ex.getClass().getSimpleName());
            return "FAILED";
        }
    }

    /** What the shopper is told for each status; null means no email for that status. */
    static Email content(String status, String shop, String orderRef) {
        String s = status == null ? "" : status;
        return switch (s) {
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

    static String html(Email email, String name, String shop, String trackingNumber, String trackBaseUrl) {
        String link = trackBaseUrl + "/track/" + trackingNumber;
        return """
                <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#101828">
                  <div style="background:#0f172a;color:#fff;padding:16px 20px;border-radius:12px 12px 0 0;font-weight:700">%s <span style="color:#f97316">· delivered by SwiftDrop</span></div>
                  <div style="border:1px solid #e4e7ec;border-top:0;padding:20px;border-radius:0 0 12px 12px">
                    <p style="margin:0 0 8px">Hi %s,</p>
                    <h2 style="margin:0 0 8px;font-size:20px">%s</h2>
                    <p style="margin:0 0 16px;color:#475467">%s</p>
                    <p style="margin:0 0 18px">Tracking number: <b>%s</b></p>
                    <a href="%s" style="display:inline-block;background:#f97316;color:#fff;text-decoration:none;padding:10px 18px;border-radius:10px;font-weight:700">Track your parcel</a>
                    <p style="margin:20px 0 0;font-size:12px;color:#98a2b3">You get this email because you ordered from %s.</p>
                  </div>
                </div>
                """.formatted(esc(shop), esc(name), esc(email.headline()), esc(email.detail()), esc(trackingNumber),
                esc(link), esc(shop));
    }

    private static String esc(String value) { return HtmlUtils.htmlEscape(value == null ? "" : value); }

    private static String text(Object value, String fallback) {
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value).trim();
    }
}
