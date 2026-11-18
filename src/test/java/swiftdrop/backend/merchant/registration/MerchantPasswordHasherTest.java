package swiftdrop.backend.merchant.registration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MerchantPasswordHasherTest {

    private final MerchantPasswordHasher hasher = new MerchantPasswordHasher();

    @Test
    void hashNeverContainsThePlainPassword() {
        String stored = hasher.hash("secret123");

        assertFalse(stored.contains("secret123"));
        assertTrue(stored.startsWith("pbkdf2_sha256$"));
    }

    @Test
    void matchesAcceptsCorrectPasswordAndRejectsWrongOne() {
        String stored = hasher.hash("secret123");

        assertTrue(hasher.matches("secret123", stored));
        assertFalse(hasher.matches("secret124", stored));
    }

    @Test
    void samePasswordGetsDifferentSalts() {
        assertNotEquals(hasher.hash("secret123"), hasher.hash("secret123"));
    }

    @Test
    void matchesRejectsMalformedOrMissingValues() {
        assertFalse(hasher.matches("secret123", "not-a-hash"));
        assertFalse(hasher.matches("secret123", null));
        assertFalse(hasher.matches(null, hasher.hash("secret123")));
    }
}
