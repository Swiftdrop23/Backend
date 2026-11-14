package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory brute-force protection: 5 failed logins per email+IP in 15 minutes. Resets on restart. */
@Component
@Profile("!worker")
public class LoginRateLimiter {
    private static final int MAX_FAILURES = 5;
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private record Attempts(int count, Instant windowStart) {}

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    public void check(String key) {
        Attempts a = attempts.get(key);
        if (a != null && a.count() >= MAX_FAILURES && Instant.now().isBefore(a.windowStart().plus(WINDOW))) {
            throw new AuthException(429, "Too many failed attempts. Please try again in a few minutes.");
        }
    }

    public void recordFailure(String key) {
        Instant now = Instant.now();
        attempts.merge(key, new Attempts(1, now), (old, fresh) ->
                now.isAfter(old.windowStart().plus(WINDOW))
                        ? new Attempts(1, now)
                        : new Attempts(old.count() + 1, old.windowStart()));
    }

    public void reset(String key) {
        attempts.remove(key);
    }
}
