package swiftdrop.backend.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AdminSessionService {
    private final String email;
    private final String password;
    private final long ttlSeconds;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Instant> sessions = new ConcurrentHashMap<>();

    public AdminSessionService(@Value("${swiftdrop.admin.email:}") String email,
                               @Value("${swiftdrop.admin.password:}") String password,
                               @Value("${swiftdrop.admin.session-ttl-seconds:28800}") long ttlSeconds) {
        this.email = email.trim();
        this.password = password;
        this.ttlSeconds = Math.max(300, Math.min(ttlSeconds, 86400));
    }

    public boolean configured() { return !email.isBlank() && !password.isBlank(); }
    public String email() { return email; }

    public boolean credentialsMatch(String suppliedEmail, String suppliedPassword) {
        return configured()
                && MessageDigest.isEqual(email.getBytes(StandardCharsets.UTF_8),
                        (suppliedEmail == null ? "" : suppliedEmail.trim()).getBytes(StandardCharsets.UTF_8))
                && MessageDigest.isEqual(password.getBytes(StandardCharsets.UTF_8),
                        (suppliedPassword == null ? "" : suppliedPassword).getBytes(StandardCharsets.UTF_8));
    }

    public String createSession() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, Instant.now().plusSeconds(ttlSeconds));
        return token;
    }

    public boolean isActive(String token) {
        if (token == null || token.isBlank()) return false;
        Instant expires = sessions.get(token);
        if (expires == null) return false;
        if (!expires.isAfter(Instant.now())) {
            sessions.remove(token, expires);
            return false;
        }
        return true;
    }

    public void revoke(String token) { if (token != null) sessions.remove(token); }
}
