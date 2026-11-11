package swiftdrop.backend.tracking.api;

import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class TrackingRateLimitFilterTests {
    /** Fake clock so refills can be tested without waiting. */
    static final class FakeTime implements TimeMeter {
        final AtomicLong nanos = new AtomicLong(1_000_000_000L);
        @Override public long currentTimeNanos() { return nanos.get(); }
        @Override public boolean isWallClockBased() { return false; }
        void advance(Duration d) { nanos.addAndGet(d.toNanos()); }
    }

    private final FakeTime time = new FakeTime();

    private TrackingRateLimitFilter filter(boolean trustForwarded, int maxClients) {
        return new TrackingRateLimitFilter(new TrackingRateLimitFilter.Limit(3, Duration.ofMinutes(1)),
                new TrackingRateLimitFilter.Limit(2, Duration.ofMinutes(1)), trustForwarded, maxClients, time);
    }

    private static MockHttpServletResponse call(TrackingRateLimitFilter filter, String path, String ip, String forwardedFor)
            throws Exception {
        var request = new MockHttpServletRequest("GET", path);
        request.setRemoteAddr(ip);
        if (forwardedFor != null) request.addHeader("X-Forwarded-For", forwardedFor);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletResponse call(TrackingRateLimitFilter filter, String path, String ip) throws Exception {
        return call(filter, path, ip, null);
    }

    @Test void allowsUpToTheLimitThenReturns429WithRetryAfter() throws Exception {
        var f = filter(false, 100);
        for (int i = 0; i < 3; i++) {
            var ok = call(f, "/api/v1/tracking/public/SD-000123", "10.0.0.1");
            assertEquals(200, ok.getStatus());
            assertEquals(String.valueOf(2 - i), ok.getHeader("X-RateLimit-Remaining"));
        }
        var limited = call(f, "/api/v1/tracking/public/SD-000124", "10.0.0.1");
        assertEquals(429, limited.getStatus());
        assertTrue(limited.getContentAsString().contains("\"code\":\"RATE_LIMITED\""));
        assertTrue(Integer.parseInt(limited.getHeader("Retry-After")) >= 1);
    }

    @Test void allowanceRefillsOverTime() throws Exception {
        var f = filter(false, 100);
        for (int i = 0; i < 3; i++) call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1");
        assertEquals(429, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1").getStatus());

        time.advance(Duration.ofSeconds(20)); // 3 per minute = one every 20s
        assertEquals(200, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1").getStatus());
        assertEquals(429, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1").getStatus());
    }

    @Test void eachClientHasItsOwnAllowance() throws Exception {
        var f = filter(false, 100);
        for (int i = 0; i < 3; i++) call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1");
        assertEquals(429, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1").getStatus());
        assertEquals(200, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.2").getStatus());
    }

    @Test void liveStreamsHaveTheirOwnSmallerLimit() throws Exception {
        var f = filter(false, 100);
        assertEquals(200, call(f, "/api/v1/tracking/live/SD-1", "10.0.0.1").getStatus());
        assertEquals(200, call(f, "/api/v1/tracking/live/SD-1", "10.0.0.1").getStatus());
        assertEquals(429, call(f, "/api/v1/tracking/live/SD-1", "10.0.0.1").getStatus());
        // Public lookups are counted separately.
        assertEquals(200, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1").getStatus());
    }

    @Test void signedInEndpointsAreNotLimited() throws Exception {
        var f = filter(false, 100);
        for (int i = 0; i < 10; i++) {
            assertEquals(200, call(f, "/api/v1/tracking/history", "10.0.0.1").getStatus());
            assertEquals(200, call(f, "/api/v1/tracking/parcels/SD-1", "10.0.0.1").getStatus());
        }
        assertEquals(0, f.trackedClients());
    }

    @Test void forwardedForIsIgnoredUnlessTrusted() throws Exception {
        var f = filter(false, 100);
        // A client cannot dodge the limit by sending a different fake header each time.
        for (int i = 0; i < 3; i++) call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1", "1.1.1." + i);
        assertEquals(429, call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1", "9.9.9.9").getStatus());
    }

    @Test void trustedProxyUsesTheLastForwardedAddress() throws Exception {
        var f = filter(true, 100);
        // Nginx appends the real client address; earlier entries can be faked by the client.
        for (int i = 0; i < 3; i++) call(f, "/api/v1/tracking/public/SD-1", "172.18.0.5", "6.6.6." + i + ", 203.0.113.7");
        assertEquals(429, call(f, "/api/v1/tracking/public/SD-1", "172.18.0.5", "203.0.113.7").getStatus());
        assertEquals(200, call(f, "/api/v1/tracking/public/SD-1", "172.18.0.5", "203.0.113.8").getStatus());
    }

    @Test void idleClientsAreForgottenToBoundMemory() throws Exception {
        var f = filter(false, 2);
        call(f, "/api/v1/tracking/public/SD-1", "10.0.0.1");
        call(f, "/api/v1/tracking/public/SD-1", "10.0.0.2");
        time.advance(Duration.ofMinutes(2));
        call(f, "/api/v1/tracking/public/SD-1", "10.0.0.3");
        assertEquals(1, f.trackedClients());
    }
}
