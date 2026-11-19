package swiftdrop.backend.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits sign-in, registration and password-reset attempts per client address and email
 * (Member 1). In-memory fixed window: {@value #MAX_ATTEMPTS} attempts per 15 minutes.
 */
@Component
public class LoginRateLimiter {

    static final int MAX_ATTEMPTS = 10;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private record Window(Instant start, int count) {}

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public LoginRateLimiter() {
        this(Clock.systemUTC());
    }

    LoginRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Counts one attempt and throws 429 when the limit is exceeded. */
    public void check(String action, String clientAddress, String email) {
        String key = action + "|" + clientAddress + "|" + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
        Instant now = clock.instant();
        Window window = windows.compute(key, (k, current) ->
                current == null || !now.isBefore(current.start().plus(WINDOW))
                        ? new Window(now, 1)
                        : new Window(current.start(), current.count() + 1));
        if (window.count() > MAX_ATTEMPTS) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many attempts. Please wait a few minutes and try again.");
        }
        if (windows.size() > 50_000) {
            windows.entrySet().removeIf(e -> !now.isBefore(e.getValue().start().plus(WINDOW)));
        }
    }

    /** Clears the counter after a successful sign-in. */
    public void reset(String action, String clientAddress, String email) {
        windows.remove(action + "|" + clientAddress + "|" + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT)));
    }
}
