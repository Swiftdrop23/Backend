package swiftdrop.backend.shared.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * One place that actually puts an email on the wire.
 *
 * <p>Two transports, picked at runtime:
 * <ul>
 *   <li><b>Brevo HTTPS API</b> when {@code BREVO_API_KEY} is set. Managed hosts commonly block outbound
 *       SMTP ports (25/465/587) to stop spam, and port 443 is the way out.</li>
 *   <li><b>SMTP</b> otherwise, so local development with MAIL_USERNAME / MAIL_PASSWORD is unchanged.</li>
 * </ul>
 *
 * <p>Returns the delivery result the notification tables already store: SENT, FAILED or LOGGED.
 */
@Component
public class EmailGateway {

    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String LOGGED = "LOGGED";

    private static final URI BREVO = URI.create("https://api.brevo.com/v3/smtp/email");
    private static final Logger log = LoggerFactory.getLogger(EmailGateway.class);

    private final ObjectProvider<JavaMailSender> mail;
    private final ObjectMapper json;
    private final String from;
    private final String fromName;
    private final String brevoKey;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public EmailGateway(ObjectProvider<JavaMailSender> mail,
                        ObjectMapper json,
                        @Value("${spring.mail.username:}") String from,
                        @Value("${swiftdrop.mail.from-name:SwiftDrop}") String fromName,
                        @Value("${swiftdrop.mail.brevo-api-key:}") String brevoKey) {
        this.mail = mail;
        this.json = json;
        this.from = from == null ? "" : from.trim();
        this.fromName = fromName == null || fromName.isBlank() ? "SwiftDrop" : fromName.trim();
        this.brevoKey = brevoKey == null ? "" : brevoKey.trim();
    }

    /** True when some transport is configured; false means callers should only log the message. */
    public boolean configured() {
        return !from.isEmpty() && (!brevoKey.isEmpty() || mail.getIfAvailable() != null);
    }

    public String send(String to, String recipientName, String subject, String html) {
        if (from.isEmpty()) return LOGGED;
        if (!brevoKey.isEmpty()) return sendOverHttps(to, recipientName, subject, html);
        return sendOverSmtp(to, subject, html);
    }

    private String sendOverHttps(String to, String recipientName, String subject, String html) {
        try {
            Map<String, Object> recipient = recipientName == null || recipientName.isBlank()
                    ? Map.of("email", to)
                    : Map.of("email", to, "name", recipientName);
            String body = json.writeValueAsString(Map.of(
                    "sender", Map.of("email", from, "name", fromName),
                    "to", List.of(recipient),
                    "subject", subject,
                    "htmlContent", html));
            HttpRequest request = HttpRequest.newBuilder(BREVO)
                    .timeout(Duration.ofSeconds(10))
                    .header("api-key", brevoKey)
                    .header("content-type", "application/json")
                    .header("accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) return SENT;
            log.warn("Brevo rejected the email ({}): {}", response.statusCode(), response.body());
            return FAILED;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return FAILED;
        } catch (Exception ex) {
            log.warn("Email could not be sent over HTTPS: {}", ex.getClass().getSimpleName());
            return FAILED;
        }
    }

    private String sendOverSmtp(String to, String subject, String html) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) return LOGGED;
        try {
            var mime = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(html, true);
            sender.send(mime);
            return SENT;
        } catch (Exception ex) {
            log.warn("Email could not be sent over SMTP: {}", ex.getClass().getSimpleName());
            return FAILED;
        }
    }
}
