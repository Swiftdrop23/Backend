package swiftdrop.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.admin.AdminSessionService;
import swiftdrop.backend.merchant.registration.Merchant;
import swiftdrop.backend.merchant.registration.MerchantPasswordHasher;
import swiftdrop.backend.merchant.registration.MerchantRepository;
import swiftdrop.backend.merchant.registration.MerchantStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Login, registration, refresh and password tests (Member 1). */
class AuthServiceTest {

    private static final MerchantPasswordHasher MERCHANT_HASHER = new MerchantPasswordHasher();
    private static final UserPasswordHasher HASHER = new UserPasswordHasher(MERCHANT_HASHER, 4);
    private static final String PASSWORD = "Secret@123";
    private static final String PASSWORD_HASH = HASHER.hash(PASSWORD);
    private static final String MERCHANT_PASSWORD_HASH = MERCHANT_HASHER.hash(PASSWORD);

    private final UserStore users = mock(UserStore.class);
    private final TokenStore tokens = mock(TokenStore.class);
    private final MerchantRepository merchants = mock(MerchantRepository.class);
    private final AdminSessionService configAdmin = new AdminSessionService("boss@swiftdrop.test", "BossPass99", 28800);
    private final JwtService jwt = new JwtService("unit-test-secret-of-at-least-32-chars!!", 900, Clock.systemUTC());
    private final AuthService auth = new AuthService(users, tokens, merchants, configAdmin, HASHER, MERCHANT_HASHER, jwt, 7, false);

    private static UserStore.UserRecord user(String id, Role role, boolean enabled) {
        return new UserStore.UserRecord(id, id + "@example.com", "Name " + id, null, PASSWORD_HASH, role,
                enabled ? UserStore.ACTIVE : UserStore.DISABLED, Instant.now());
    }

    private static Merchant merchant(long id, MerchantStatus status) throws Exception {
        Merchant m = new Merchant();
        var setId = Merchant.class.getDeclaredMethod("setId", Long.class);
        setId.setAccessible(true);
        setId.invoke(m, id);
        m.setEmail("shop@example.com");
        m.setBusinessName("Shop");
        m.setPasswordHash(MERCHANT_PASSWORD_HASH);
        m.setStatus(status);
        m.setRejectionReason("Missing documents");
        return m;
    }

    @Test
    void customerSignInReturnsAVerifiableTokenAndRefreshToken() {
        when(users.findByEmail("c1@example.com")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, true)));
        when(tokens.issueRefreshToken(eq("c1"), any(Duration.class))).thenReturn("refresh-1");

        AuthService.AuthResult result = auth.login("c1@example.com", PASSWORD);

        assertEquals("refresh-1", result.refreshToken());
        assertEquals(Role.CUSTOMER, jwt.verify(result.token()).orElseThrow().role());
    }

    @Test
    void everyStaffRoleSignsInWithItsOwnRole() {
        for (Role role : new Role[]{Role.COURIER, Role.DISPATCHER, Role.ADMIN}) {
            String id = role.name().toLowerCase();
            when(users.findByEmail(id + "@example.com")).thenReturn(Optional.of(user(id, role, true)));
            assertEquals(role, jwt.verify(auth.login(id + "@example.com", PASSWORD).token()).orElseThrow().role());
        }
    }

    @Test
    void wrongPasswordIsRejectedWithAGenericMessage() {
        when(users.findByEmail("c1@example.com")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, true)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> auth.login("c1@example.com", "Wrong123"));

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals(AuthService.WRONG_CREDENTIALS, ex.getReason());
    }

    @Test
    void unknownEmailGetsTheSameMessageAsAWrongPassword() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> auth.login("nobody@example.com", PASSWORD));

        assertEquals(AuthService.WRONG_CREDENTIALS, ex.getReason());
    }

    @Test
    void disabledAccountsCannotSignIn() {
        when(users.findByEmail("c1@example.com")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, false)));

        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> auth.login("c1@example.com", PASSWORD)).getStatusCode());
    }

    @Test
    void approvedMerchantsSignInAsMerchant() throws Exception {
        when(merchants.findFirstByEmailIgnoreCase("shop@example.com")).thenReturn(Optional.of(merchant(5, MerchantStatus.APPROVED)));

        AuthUser user = jwt.verify(auth.login("shop@example.com", PASSWORD).token()).orElseThrow();

        assertEquals(Role.MERCHANT, user.role());
        assertEquals(5L, user.merchantId());
    }

    @Test
    void pendingAndRejectedMerchantsAreBlocked() throws Exception {
        when(merchants.findFirstByEmailIgnoreCase("shop@example.com")).thenReturn(Optional.of(merchant(5, MerchantStatus.PENDING)));
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> auth.login("shop@example.com", PASSWORD)).getStatusCode());

        when(merchants.findFirstByEmailIgnoreCase("shop@example.com")).thenReturn(Optional.of(merchant(5, MerchantStatus.REJECTED)));
        ResponseStatusException rejected = assertThrows(ResponseStatusException.class, () -> auth.login("shop@example.com", PASSWORD));
        assertTrue(rejected.getReason().contains("Missing documents"));
    }

    @Test
    void configuredAdminStillSignsIn() {
        AuthUser admin = jwt.verify(auth.login("boss@swiftdrop.test", "BossPass99").token()).orElseThrow();

        assertEquals(Role.ADMIN, admin.role());
        assertEquals(AuthUser.CONFIG_ADMIN_ID, admin.id());
    }

    @Test
    void registrationHashesThePasswordAndCreatesACustomer() {
        when(users.create(any(), any(), any(), any(), any())).thenAnswer(inv ->
                new UserStore.UserRecord("42", inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        inv.getArgument(3), inv.getArgument(4), UserStore.ACTIVE, Instant.now()));

        UserStore.UserRecord created = auth.registerCustomer("Nimal", "nimal@example.com", "0771234567", PASSWORD);

        assertEquals(Role.CUSTOMER, created.role());
        assertNotEquals(PASSWORD, created.passwordHash());
        assertTrue(created.passwordHash().startsWith("$2a$"), "new users get BCrypt hashes");
        assertTrue(HASHER.matches(PASSWORD, created.passwordHash()));
    }

    @Test
    void weakPasswordsAreRejected() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> auth.registerCustomer("Nimal", "nimal@example.com", null, "short")).getStatusCode());
        verify(users, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void duplicateEmailsAreRejected() {
        when(users.emailExists("taken@example.com")).thenReturn(true);

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> auth.registerCustomer("Nimal", "taken@example.com", null, PASSWORD)).getStatusCode());
    }

    @Test
    void refreshRotatesTheToken() {
        when(tokens.consumeRefreshToken("old")).thenReturn(Optional.of("c1"));
        when(users.findById("c1")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, true)));
        when(tokens.issueRefreshToken(eq("c1"), any(Duration.class))).thenReturn("new");

        AuthService.AuthResult result = auth.refresh("old");

        assertEquals("new", result.refreshToken());
        verify(tokens).consumeRefreshToken("old");
    }

    @Test
    void usedOrUnknownRefreshTokensAreRejected() {
        when(tokens.consumeRefreshToken("old")).thenReturn(Optional.empty());

        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> auth.refresh("old")).getStatusCode());
    }

    @Test
    void refreshStopsWorkingOnceAnAccountIsDisabled() {
        when(tokens.consumeRefreshToken("old")).thenReturn(Optional.of("c1"));
        when(users.findById("c1")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, false)));

        assertThrows(ResponseStatusException.class, () -> auth.refresh("old"));
    }

    @Test
    void forgotPasswordNeverRevealsTheTokenUnlessDevModeIsOn() {
        when(users.findByEmail("c1@example.com")).thenReturn(Optional.of(user("c1", Role.CUSTOMER, true)));
        when(tokens.issueResetToken(eq("c1"), any(Duration.class))).thenReturn("reset-token");

        assertTrue(auth.forgotPassword("c1@example.com").isEmpty());
        assertTrue(auth.forgotPassword("nobody@example.com").isEmpty());

        AuthService dev = new AuthService(users, tokens, merchants, configAdmin, HASHER, MERCHANT_HASHER, jwt, 7, true);
        assertEquals(Optional.of("reset-token"), dev.forgotPassword("c1@example.com"));
    }

    @Test
    void resetPasswordStoresANewHashAndSignsOutEverywhere() {
        when(tokens.consumeResetToken("reset-token")).thenReturn(Optional.of("c1"));

        auth.resetPassword("reset-token", "NewSecret@456");

        verify(users).updatePassword(eq("c1"), argThat(hash -> HASHER.matches("NewSecret@456", hash)));
        verify(tokens).revokeAllFor("c1");
    }

    @Test
    void pendingUserAccountsCannotSignInYet() {
        when(users.findByEmail("p1@example.com")).thenReturn(Optional.of(new UserStore.UserRecord("7", "p1@example.com",
                "P", null, PASSWORD_HASH, Role.CUSTOMER, "PENDING", Instant.now())));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> auth.login("p1@example.com", PASSWORD));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertTrue(ex.getReason().contains("approval"));
    }

    @Test
    void existingBcryptAndPbkdf2HashesBothVerify() {
        assertTrue(HASHER.matches(PASSWORD, PASSWORD_HASH));
        assertTrue(HASHER.matches("SwiftDrop@2026", "$2a$12$U5xj5jMUjY9RFpAAif6mGequOiOd0C4ac4Q/edIuok8Ttfkf1M70S"),
                "seeded demo hash (V11) must verify");
        assertTrue(HASHER.matches(PASSWORD, MERCHANT_PASSWORD_HASH));
        assertFalse(HASHER.matches("wrong", PASSWORD_HASH));
        assertFalse(HASHER.matches(PASSWORD, null));
    }
}
