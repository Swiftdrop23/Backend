package swiftdrop.backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Issues and verifies HS256 JSON Web Tokens using only the JDK (Member 1).
 *
 * <p>Only tokens signed with our secret, using exactly the header we issue, are accepted, so
 * "alg":"none" and algorithm-switching tricks are rejected. The secret comes from
 * SWIFTDROP_JWT_SECRET; without it a random secret is generated at start-up, which means every
 * token becomes invalid after a restart.
 */
@Component
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String HEADER = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private static final int MIN_SECRET_BYTES = 32;

    private final byte[] secret;
    private final long accessTtlSeconds;
    private final Clock clock;

    @Autowired
    public JwtService(@Value("${swiftdrop.auth.jwt-secret:}") String configuredSecret,
                      @Value("${swiftdrop.auth.access-token-ttl-seconds:900}") long accessTtlSeconds) {
        this(configuredSecret, accessTtlSeconds, Clock.systemUTC());
    }

    JwtService(String configuredSecret, long accessTtlSeconds, Clock clock) {
        byte[] bytes = configuredSecret == null ? new byte[0] : configuredSecret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            bytes = new byte[MIN_SECRET_BYTES];
            new SecureRandom().nextBytes(bytes);
            log.warn("SWIFTDROP_JWT_SECRET is missing or shorter than {} characters; using a random secret. "
                    + "Sign-ins will not survive a restart.", MIN_SECRET_BYTES);
        }
        this.secret = bytes;
        this.accessTtlSeconds = Math.max(60, accessTtlSeconds);
        this.clock = clock;
    }

    public long accessTtlSeconds() {
        return accessTtlSeconds;
    }

    public String issue(AuthUser user) {
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", user.id());
        claims.put("role", user.role().name());
        if (user.email() != null) {
            claims.put("email", user.email());
        }
        if (user.name() != null) {
            claims.put("name", user.name());
        }
        if (user.merchantId() != null) {
            claims.put("mid", user.merchantId());
        }
        claims.put("typ", "access");
        claims.put("iat", now);
        claims.put("exp", now + accessTtlSeconds);

        String payload = base64Url(FlatJson.write(claims).getBytes(StandardCharsets.UTF_8));
        String unsigned = HEADER + "." + payload;
        return unsigned + "." + base64Url(sign(unsigned));
    }

    /** Returns the account inside a valid, unexpired access token; empty for anything else. */
    public Optional<AuthUser> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !HEADER.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            byte[] expected = sign(parts[0] + "." + parts[1]);
            byte[] actual = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expected, actual)) {
                return Optional.empty();
            }
            Map<String, String> claims = FlatJson.read(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            if (!"access".equals(claims.get("typ"))) {
                return Optional.empty();
            }
            long exp = Long.parseLong(claims.getOrDefault("exp", "0"));
            if (clock.instant().getEpochSecond() >= exp) {
                return Optional.empty();
            }
            Role role = Role.parse(claims.get("role"));
            String subject = claims.get("sub");
            if (role == null || subject == null || subject.isBlank()) {
                return Optional.empty();
            }
            String mid = claims.get("mid");
            return Optional.of(new AuthUser(subject, claims.get("email"), claims.get("name"), role,
                    mid == null ? null : Long.valueOf(mid)));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /** Cheap shape check so non-JWT bearer tokens (merchant API keys, admin sessions) are left alone. */
    public static boolean looksLikeJwt(String token) {
        return token != null && token.startsWith(HEADER + ".");
    }

    private byte[] sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Minimal JSON for flat objects of strings and numbers; enough for our own claims. */
    static final class FlatJson {

        private FlatJson() {
        }

        static String write(Map<String, Object> values) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(quote(entry.getKey())).append(':');
                Object value = entry.getValue();
                out.append(value instanceof Number ? value.toString() : quote(String.valueOf(value)));
            }
            return out.append('}').toString();
        }

        static Map<String, String> read(String json) {
            Map<String, String> result = new LinkedHashMap<>();
            int[] pos = {skip(json, 0)};
            expect(json, pos, '{');
            pos[0] = skip(json, pos[0]);
            if (peek(json, pos) == '}') {
                return result;
            }
            while (true) {
                pos[0] = skip(json, pos[0]);
                String key = readString(json, pos);
                pos[0] = skip(json, pos[0]);
                expect(json, pos, ':');
                pos[0] = skip(json, pos[0]);
                String value = peek(json, pos) == '"' ? readString(json, pos) : readNumber(json, pos);
                result.put(key, value);
                pos[0] = skip(json, pos[0]);
                char next = peek(json, pos);
                pos[0]++;
                if (next == '}') {
                    return result;
                }
                if (next != ',') {
                    throw new IllegalArgumentException("Malformed token payload");
                }
            }
        }

        private static String quote(String value) {
            StringBuilder out = new StringBuilder("\"");
            for (char c : value.toCharArray()) {
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.append('"').toString();
        }

        private static String readString(String json, int[] pos) {
            expect(json, pos, '"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = peek(json, pos);
                pos[0]++;
                if (c == '"') {
                    return out.toString();
                }
                if (c == '\\') {
                    char e = peek(json, pos);
                    pos[0]++;
                    switch (e) {
                        case '"', '\\', '/' -> out.append(e);
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'u' -> {
                            if (pos[0] + 4 > json.length()) {
                                throw new IllegalArgumentException("Malformed token payload");
                            }
                            out.append((char) Integer.parseInt(json.substring(pos[0], pos[0] + 4), 16));
                            pos[0] += 4;
                        }
                        default -> throw new IllegalArgumentException("Malformed token payload");
                    }
                } else {
                    out.append(c);
                }
            }
        }

        private static String readNumber(String json, int[] pos) {
            int start = pos[0];
            while (pos[0] < json.length() && "-0123456789".indexOf(json.charAt(pos[0])) >= 0) {
                pos[0]++;
            }
            if (start == pos[0]) {
                throw new IllegalArgumentException("Malformed token payload");
            }
            return json.substring(start, pos[0]);
        }

        private static char peek(String json, int[] pos) {
            if (pos[0] >= json.length()) {
                throw new IllegalArgumentException("Malformed token payload");
            }
            return json.charAt(pos[0]);
        }

        private static void expect(String json, int[] pos, char c) {
            if (peek(json, pos) != c) {
                throw new IllegalArgumentException("Malformed token payload");
            }
            pos[0]++;
        }

        private static int skip(String json, int pos) {
            while (pos < json.length() && Character.isWhitespace(json.charAt(pos))) {
                pos++;
            }
            return pos;
        }
    }
}
