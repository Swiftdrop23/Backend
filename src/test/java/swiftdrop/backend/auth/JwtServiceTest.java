package swiftdrop.backend.auth;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-at-least-32-characters-long";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    private final JwtService jwt = new JwtService(SECRET, 900, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issuedTokenVerifiesWithTheSameAccount() {
        AuthUser user = new AuthUser("user-1", "nimal@example.com", "Nimal \"N\" Perera", Role.CUSTOMER, null);

        AuthUser verified = jwt.verify(jwt.issue(user)).orElseThrow();

        assertEquals(user, verified);
    }

    @Test
    void merchantTokensCarryTheMerchantId() {
        AuthUser merchant = new AuthUser("merchant-7", "shop@example.com", "Shop", Role.MERCHANT, 7L);

        assertEquals(7L, jwt.verify(jwt.issue(merchant)).orElseThrow().merchantId());
    }

    @Test
    void tamperedTokensAreRejected() {
        String token = jwt.issue(new AuthUser("user-1", null, null, Role.CUSTOMER, null));
        String[] parts = token.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"user-1\",\"role\":\"ADMIN\",\"typ\":\"access\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));

        assertTrue(jwt.verify(parts[0] + "." + forgedPayload + "." + parts[2]).isEmpty());
    }

    @Test
    void tokensSignedWithAnotherSecretAreRejected() {
        JwtService other = new JwtService("a-completely-different-secret-of-32-chars", 900, Clock.fixed(NOW, ZoneOffset.UTC));

        String token = other.issue(new AuthUser("user-1", null, null, Role.ADMIN, null));

        assertTrue(jwt.verify(token).isEmpty());
    }

    @Test
    void expiredTokensAreRejected() {
        String token = jwt.issue(new AuthUser("user-1", null, null, Role.COURIER, null));
        JwtService later = new JwtService(SECRET, 900, Clock.fixed(NOW.plusSeconds(901), ZoneOffset.UTC));

        assertTrue(later.verify(token).isEmpty());
    }

    @Test
    void unsignedAlgNoneTokensAreRejected() {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"x\",\"role\":\"ADMIN\",\"typ\":\"access\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));

        assertTrue(jwt.verify(header + "." + payload + ".").isEmpty());
        assertFalse(JwtService.looksLikeJwt(header + "." + payload + "."));
    }

    @Test
    void garbageIsRejectedWithoutExceptions() {
        assertTrue(jwt.verify(null).isEmpty());
        assertTrue(jwt.verify("not-a-token").isEmpty());
        assertTrue(jwt.verify("a.b.c").isEmpty());
        assertFalse(JwtService.looksLikeJwt("random-merchant-api-token"));
    }

    @Test
    void flatJsonRoundTripsEscapedText() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", "line1\nline2 \"quoted\" \\ back");
        values.put("exp", 123L);

        Map<String, String> parsed = JwtService.FlatJson.read(JwtService.FlatJson.write(values));

        assertEquals("line1\nline2 \"quoted\" \\ back", parsed.get("name"));
        assertEquals("123", parsed.get("exp"));
    }
}
