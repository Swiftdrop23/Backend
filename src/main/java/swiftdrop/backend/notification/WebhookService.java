package swiftdrop.backend.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class WebhookService {
    public record Delivery(UUID id, String merchant, String trackingNumber, String newStatus,
                           String result, OffsetDateTime createdAt, int attemptCount) {
        public String event() {
            return trackingNumber == null ? "webhook.test" : "parcel.status.changed";
        }

        public Map<String, String> payload() {
            return trackingNumber == null ? Map.of("event", event())
                    : Map.of("event", event(), "trackingNumber", trackingNumber, "newStatus", newStatus);
        }
    }
    public record Attempt(int attempt, OffsetDateTime attemptedAt, Integer httpStatus, String error) {}
    public record Details(Delivery delivery, Map<String, String> payload, List<Attempt> attempts) {}
    public record FailedDelivery(Delivery delivery, String lastError) {}

    private static final int MAX_ATTEMPTS = 5;
    private static final String DELIVERY_COLUMNS = """
            SELECT d.*, (SELECT count(*) FROM webhook_delivery_attempts a WHERE a.delivery_id = d.id) AS attempt_count
            FROM webhook_deliveries d
            """;
    private static final RowMapper<Delivery> DELIVERY = (row, index) -> new Delivery(
            row.getObject("id", UUID.class), row.getString("merchant_id"), row.getString("tracking_number"),
            row.getString("new_status"), row.getString("result"), row.getObject("created_at", OffsetDateTime.class),
            row.getInt("attempt_count"));

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Set<String> allowedEndpoints;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public WebhookService(JdbcTemplate jdbc, ObjectMapper json,
                          @Value("${swiftdrop.webhooks.allowed-endpoints:}") String allowedEndpoints) {
        this.jdbc = jdbc;
        this.json = json;
        this.allowedEndpoints = Stream.of(allowedEndpoints.split(",")).map(String::strip)
                .filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    public String endpoint(String merchant) {
        return jdbc.query("SELECT endpoint FROM merchant_webhook_endpoints WHERE merchant_id = ?",
                (row, index) -> row.getString("endpoint"), merchant).stream().findFirst().orElse("");
    }

    public String saveEndpoint(String merchant, String value) {
        String endpoint = value.strip();
        approvedEndpoint(endpoint);
        jdbc.update("""
                INSERT INTO merchant_webhook_endpoints (merchant_id, endpoint) VALUES (?, ?)
                ON CONFLICT (merchant_id) DO UPDATE SET endpoint = EXCLUDED.endpoint
                """, merchant, endpoint);
        return endpoint;
    }

    public UUID queueTest(String merchant) {
        UUID id = UUID.randomUUID();
        if (!queue(id, merchant, null, null)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Save a webhook endpoint first.");
        }
        return id;
    }

    // Call from the merchant order flow with a stable event ID and server-verified ownership.
    public void queueParcelStatus(UUID eventId, String merchant, String trackingNumber, String status) {
        queue(eventId, merchant, trackingNumber, status);
    }

    private boolean queue(UUID id, String merchant, String trackingNumber, String status) {
        return jdbc.update("""
                INSERT INTO webhook_deliveries (id, merchant_id, endpoint, tracking_number, new_status, result)
                SELECT ?, merchant_id, endpoint, ?, ?, 'PENDING' FROM merchant_webhook_endpoints WHERE merchant_id = ?
                ON CONFLICT (id) DO NOTHING
                """, id, trackingNumber, status, merchant) == 1;
    }

    public List<Delivery> list(String merchant) {
        return jdbc.query(DELIVERY_COLUMNS + """
                WHERE d.merchant_id = ? AND d.result <> 'DISCARDED'
                ORDER BY d.created_at DESC, d.id LIMIT 100
                """, DELIVERY, merchant);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Details details(String merchant, UUID id) {
        Delivery delivery = jdbc.query(DELIVERY_COLUMNS + """
                WHERE d.id = ? AND d.merchant_id = ? AND d.result <> 'DISCARDED'
                """, DELIVERY, id, merchant).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Webhook delivery not found."));
        List<Attempt> attempts = jdbc.query("""
                SELECT attempt, attempted_at, http_status, error FROM webhook_delivery_attempts
                WHERE delivery_id = ? ORDER BY attempt
                """, (row, index) -> new Attempt(row.getInt("attempt"), row.getObject("attempted_at", OffsetDateTime.class),
                row.getObject("http_status", Integer.class), row.getString("error")), id);
        return new Details(delivery, delivery.payload(), attempts);
    }

    public List<FailedDelivery> failed() {
        return jdbc.query("""
                SELECT d.*, a.attempt AS attempt_count, a.error AS last_error
                FROM webhook_deliveries d JOIN LATERAL (
                    SELECT attempt, error FROM webhook_delivery_attempts WHERE delivery_id = d.id ORDER BY attempt DESC LIMIT 1
                ) a ON true
                WHERE d.result = 'FAILED' ORDER BY d.created_at DESC, d.id LIMIT 100
                """, (row, index) -> new FailedDelivery(DELIVERY.mapRow(row, index), row.getString("last_error")));
    }

    public void retry(String merchant, UUID id) {
        requireUpdated(jdbc.update("""
                UPDATE webhook_deliveries SET result = 'PENDING', next_attempt_at = now(),
                    attempts_in_cycle = CASE WHEN result = 'FAILED' THEN 0 ELSE attempts_in_cycle END
                WHERE id = ? AND merchant_id = ? AND result IN ('FAILED', 'RETRYING')
                """, id, merchant));
    }

    public void retryFailed(UUID id) {
        requireUpdated(jdbc.update("""
                UPDATE webhook_deliveries SET result = 'PENDING', next_attempt_at = now(), attempts_in_cycle = 0
                WHERE id = ? AND result = 'FAILED'
                """, id));
    }

    public void discard(UUID id) {
        requireUpdated(jdbc.update("""
                UPDATE webhook_deliveries SET result = 'DISCARDED' WHERE id = ? AND result = 'FAILED'
                """, id));
    }

    private void requireUpdated(int count) {
        if (count == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No eligible webhook delivery found.");
    }

    @Transactional
    public void processNext() {
        var pending = jdbc.query("""
                SELECT id, merchant_id, endpoint, tracking_number, new_status, result, created_at, attempts_in_cycle
                FROM webhook_deliveries WHERE result IN ('PENDING', 'RETRYING') AND next_attempt_at <= now()
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Pending(new Delivery(row.getObject("id", UUID.class),
                row.getString("merchant_id"), row.getString("tracking_number"), row.getString("new_status"),
                row.getString("result"), row.getObject("created_at", OffsetDateTime.class), 0),
                row.getString("endpoint"), row.getInt("attempts_in_cycle")));
        if (pending.isEmpty()) return;

        Pending job = pending.getFirst();
        Outcome outcome = send(job.delivery(), job.endpoint());
        int cycle = job.cycle() + 1;
        String result = outcome.error() == null ? "SUCCESS" : cycle >= MAX_ATTEMPTS ? "FAILED" : "RETRYING";
        jdbc.update("""
                INSERT INTO webhook_delivery_attempts (delivery_id, attempt, http_status, error)
                SELECT ?, coalesce(max(attempt), 0) + 1, ?, ? FROM webhook_delivery_attempts WHERE delivery_id = ?
                """, job.delivery().id(), outcome.status(), outcome.error(), job.delivery().id());
        jdbc.update("""
                UPDATE webhook_deliveries SET result = ?, attempts_in_cycle = ?,
                    next_attempt_at = now() + make_interval(secs => ?) WHERE id = ?
                """, result, cycle, 30 * (1 << (cycle - 1)), job.delivery().id());
    }

    private Outcome send(Delivery delivery, String endpoint) {
        try {
            URI target = approvedEndpoint(endpoint);
            var request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .header("X-SwiftDrop-Delivery-Id", delivery.id().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(delivery.payload()))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            response.body().close();
            return new Outcome(status, status >= 200 && status < 300 ? null : "HTTP " + status);
        } catch (ResponseStatusException ignored) {
            return new Outcome(null, "Endpoint is not approved");
        } catch (java.net.http.HttpTimeoutException ignored) {
            return new Outcome(null, "Timeout");
        } catch (IOException ignored) {
            return new Outcome(null, "Connection failed");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Webhook processing interrupted", ex);
        }
    }

    private URI approvedEndpoint(String value) {
        if (allowedEndpoints.contains(value)) {
            try {
                URI uri = URI.create(value);
                if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                        && uri.getUserInfo() == null && uri.getFragment() == null) return uri;
            } catch (IllegalArgumentException ignored) {
                // A malformed configuration entry is treated as an unapproved endpoint.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use an approved HTTPS webhook endpoint.");
    }

    private record Pending(Delivery delivery, String endpoint, int cycle) {}
    private record Outcome(Integer status, String error) {}
}
