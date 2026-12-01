package swiftdrop.backend.auth;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

/** JWT filter, customer identity bridge, rate limiting, password policy and input validation (Member 1). */
class AuthPlumbingTest {

    private final JwtService jwt = new JwtService("plumbing-test-secret-of-32-characters!", 900, Clock.systemUTC());

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ---- JWT filter ----

    @Test
    void validJwtBecomesThePrincipalAndRole() throws Exception {
        AuthUser courier = new AuthUser("user-c", null, "Kamal", Role.COURIER, null);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/courier/deliveries");
        request.addHeader("Authorization", "Bearer " + jwt.issue(courier));
        MockFilterChain chain = new MockFilterChain();

        new JwtAuthenticationFilter(jwt).doFilter(request, new MockHttpServletResponse(), chain);

        var passed = (jakarta.servlet.http.HttpServletRequest) chain.getRequest();
        assertEquals("user-c", passed.getUserPrincipal().getName());
        assertTrue(passed.isUserInRole("COURIER"));
        assertFalse(passed.isUserInRole("ADMIN"));
        assertEquals(courier, CurrentUser.find(passed).orElseThrow());
    }

    @Test
    void nonJwtBearerTokensPassThroughUntouched() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/merchant/orders");
        request.addHeader("Authorization", "Bearer merchant-client-credential-token");
        MockFilterChain chain = new MockFilterChain();

        new JwtAuthenticationFilter(jwt).doFilter(request, new MockHttpServletResponse(), chain);

        assertSame(request, chain.getRequest());
        assertTrue(CurrentUser.find(request).isEmpty());
    }

    // ---- customer identity bridge ----

    private static void bindRequest(AuthUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (user != null) {
            request.setAttribute(CurrentUser.ATTRIBUTE, user);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void signedInCustomersBecomeTheDeliveryOwner() {
        bindRequest(new AuthUser("user-9", null, null, Role.CUSTOMER, null));

        var identity = new JwtCustomerIdentityProvider().currentCustomer();

        assertEquals(new CustomerIdentityProvider.Authenticated("user-9"), identity);
    }

    @Test
    void otherRolesAndAnonymousCallersAreNotCustomers() {
        bindRequest(new AuthUser("user-c", null, null, Role.COURIER, null));
        assertInstanceOf(CustomerIdentityProvider.Unauthenticated.class, new JwtCustomerIdentityProvider().currentCustomer());

        bindRequest(null);
        assertInstanceOf(CustomerIdentityProvider.Unauthenticated.class, new JwtCustomerIdentityProvider().currentCustomer());
    }

    // ---- rate limiting ----

    @Test
    void tooManyAttemptsAreBlockedUntilTheWindowPasses() {
        Instant start = Instant.parse("2026-11-20T10:00:00Z");
        LoginRateLimiter limiter = new LoginRateLimiter(Clock.fixed(start, ZoneOffset.UTC));
        for (int i = 0; i < LoginRateLimiter.MAX_ATTEMPTS; i++) {
            limiter.check("login", "1.2.3.4", "a@b.com");
        }
        assertThrows(ResponseStatusException.class, () -> limiter.check("login", "1.2.3.4", "a@b.com"));

        LoginRateLimiter later = new LoginRateLimiter(Clock.fixed(start.plus(LoginRateLimiter.WINDOW), ZoneOffset.UTC));
        assertDoesNotThrow(() -> later.check("login", "1.2.3.4", "a@b.com"));
    }

    // ---- password policy and validation ----

    @Test
    void passwordPolicyNeedsLengthLetterAndDigit() {
        assertTrue(PasswordPolicy.isStrong("Secret@123"));
        assertFalse(PasswordPolicy.isStrong("Secret123"));
        assertFalse(PasswordPolicy.isStrong("short1"));
        assertFalse(PasswordPolicy.isStrong("onlyletters"));
        assertFalse(PasswordPolicy.isStrong("1234567890"));
        assertFalse(PasswordPolicy.isStrong(null));
    }

    @Test
    void invalidRegistrationInputIsRejected() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();

            assertTrue(validator.validate(new AuthController.RegisterCustomerRequest("Nimal", "nimal@example.com", "0771234567", "Secret123")).isEmpty());
            assertFalse(validator.validate(new AuthController.RegisterCustomerRequest("", "nimal@example.com", null, "Secret123")).isEmpty());
            assertFalse(validator.validate(new AuthController.RegisterCustomerRequest("Nimal", "not-an-email", null, "Secret123")).isEmpty());
            assertFalse(validator.validate(new AuthController.RegisterCustomerRequest("Nimal", "nimal@example.com", "12345", "Secret123")).isEmpty());
            assertFalse(validator.validate(new AuthController.LoginRequest("nimal@example.com", "")).isEmpty());
        }
    }
}
