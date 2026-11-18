package swiftdrop.backend.tracking.api;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Per-client rate limit (Bucket4j) on the endpoints that need no login, so nobody can guess
 * tracking numbers in bulk or open thousands of live streams. Report section 6.4.
 *   /api/v1/tracking/public/**  - lookups
 *   /api/v1/tracking/live/**    - opening live streams
 */
public class TrackingRateLimitFilter extends OncePerRequestFilter {
    static final String PUBLIC_PREFIX = "/api/v1/tracking/public/";
    static final String LIVE_PREFIX = "/api/v1/tracking/live/";

    public record Limit(long requests, Duration per) {}

    private record Entry(Bucket bucket, long[] lastSeenNanos) {}

    private final Limit publicLimit;
    private final Limit liveLimit;
    private final boolean trustForwardedFor;
    private final int maxClients;
    private final TimeMeter time;
    private final Map<String, Entry> buckets = new ConcurrentHashMap<>();

    public TrackingRateLimitFilter(Limit publicLimit, Limit liveLimit, boolean trustForwardedFor, int maxClients) {
        this(publicLimit, liveLimit, trustForwardedFor, maxClients, TimeMeter.SYSTEM_MILLISECONDS);
    }

    TrackingRateLimitFilter(Limit publicLimit, Limit liveLimit, boolean trustForwardedFor, int maxClients, TimeMeter time) {
        this.publicLimit = publicLimit;
        this.liveLimit = liveLimit;
        this.trustForwardedFor = trustForwardedFor;
        this.maxClients = maxClients;
        this.time = time;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.startsWith(PUBLIC_PREFIX) || path.startsWith(LIVE_PREFIX)) || "OPTIONS".equals(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean live = path.startsWith(LIVE_PREFIX);
        Limit limit = live ? liveLimit : publicLimit;

        ConsumptionProbe probe = bucketFor((live ? "live|" : "public|") + clientKey(request), limit)
                .tryConsumeAndReturnRemaining(1);
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit.requests()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(probe.getRemainingTokens()));
        if (probe.isConsumed()) {
            chain.doFilter(request, response);
            return;
        }

        long retrySeconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1);
        response.setStatus(429);
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retrySeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Too many tracking requests. "
                + "Please wait " + retrySeconds + " seconds and try again.\"}");
    }

    private Bucket bucketFor(String key, Limit limit) {
        long now = time.currentTimeNanos();
        if (buckets.size() >= maxClients) evictIdle(now, limit.per());
        Entry entry = buckets.computeIfAbsent(key, k -> new Entry(Bucket.builder()
                .addLimit(l -> l.capacity(limit.requests()).refillGreedy(limit.requests(), limit.per()))
                .withCustomTimePrecision(time)
                .build(), new long[]{now}));
        entry.lastSeenNanos()[0] = now;
        return entry.bucket();
    }

    /** Clients idle for a whole window are back at full allowance anyway, so their buckets can go. */
    private void evictIdle(long now, Duration window) {
        long cutoff = now - window.toNanos();
        buckets.entrySet().removeIf(e -> e.getValue().lastSeenNanos()[0] < cutoff);
        if (buckets.size() >= maxClients) buckets.clear(); // under attack from many addresses: start fresh
    }

    /**
     * Behind Nginx the real client is the last address Nginx appended to X-Forwarded-For.
     * Only trusted when configured, otherwise anyone could fake the header to dodge the limit.
     */
    String clientKey(HttpServletRequest request) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String[] hops = forwarded.split(",");
                String last = hops[hops.length - 1].trim();
                if (!last.isEmpty()) return last;
            }
        }
        return request.getRemoteAddr();
    }

    int trackedClients() { return buckets.size(); }
}
