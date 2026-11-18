package swiftdrop.backend.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Slf4j
@Component
public class NotificationChannelSender {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final URI relay;
    private final String token;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public NotificationChannelSender(JdbcTemplate jdbc, ObjectMapper json,
                                     @Value("${swiftdrop.notifications.relay-url:}") String relayUrl,
                                     @Value("${swiftdrop.notifications.relay-token:}") String token) {
        this.jdbc = jdbc;
        this.json = json;
        this.relay = relayUrl.isBlank() ? null : checkedUri(relayUrl.strip());
        this.token = token;
    }

    @TransactionalEventListener
    public void afterCommit(ParcelNotificationEvent event) {
        if (relay == null || event.preferenceKey().isEmpty()) return;
        try {
            Preferences preferences = jdbc.query("""
                    SELECT email, sms, picked_up, out_for_delivery, delivered, failed
                    FROM notification_preferences WHERE customer_id = ?
                    """, (row, index) -> new Preferences(row.getBoolean("email"), row.getBoolean("sms"),
                    row.getBoolean(event.preferenceKey())), event.customerId()).stream().findFirst()
                    .orElse(new Preferences(true, false, true));
            if (!preferences.event()) return;
            if (preferences.email()) send(event, "email");
            if (preferences.sms()) send(event, "sms");
        } catch (RuntimeException ignored) {
            log.warn("Could not dispatch notification {} through the configured relay", event.id());
        }
    }

    private void send(ParcelNotificationEvent event, String channel) {
        String deliveryKey = "notification-" + event.id() + "-" + channel;
        try {
            var payload = new RelayMessage(channel, event.customerId(), event.trackingNumber(), event.status(),
                    event.message());
            var builder = HttpRequest.newBuilder(relay).timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json").header("Idempotency-Key", deliveryKey);
            if (!token.isBlank()) builder.header("Authorization", "Bearer " + token);
            var request = builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
            HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            response.body().close();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Notification relay returned HTTP {} for {}", response.statusCode(), deliveryKey);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            log.warn("Notification relay interrupted for {}", deliveryKey);
        } catch (IOException | RuntimeException ignored) {
            log.warn("Notification relay request failed for {}", deliveryKey);
        }
    }

    private static URI checkedUri(String value) {
        URI uri = URI.create(value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Notification relay must be a configured HTTPS endpoint");
        }
        return uri;
    }

    private record RelayMessage(String channel, String customerId, String trackingNumber, String status, String message) {}
    private record Preferences(boolean email, boolean sms, boolean event) {}
}
