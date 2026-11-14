package swiftdrop.backend.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import java.time.Duration;

/** The refresh token lives in an HttpOnly cookie, so JavaScript (and XSS) can never read it. */
@Component
@Profile("!worker")
public class RefreshCookies {
    public static final String NAME = "sd_refresh";

    private final boolean secure;
    private final Duration maxAge;

    public RefreshCookies(@Value("${swiftdrop.auth.cookie-secure:false}") boolean secure,
                          @Value("${swiftdrop.auth.refresh-token-days:7}") long refreshDays) {
        this.secure = secure;
        this.maxAge = Duration.ofDays(refreshDays);
    }

    public String issue(String token) { return build(token, maxAge).toString(); }

    public String clear() { return build("", Duration.ZERO).toString(); }

    private ResponseCookie build(String value, Duration age) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path("/api/auth")
                .maxAge(age)
                .build();
    }
}
