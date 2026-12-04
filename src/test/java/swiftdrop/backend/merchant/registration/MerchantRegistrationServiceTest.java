package swiftdrop.backend.merchant.registration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import swiftdrop.backend.merchant.registration.MerchantRegistrationService.RegisterMerchantRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MerchantRegistrationServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-19T04:30:00Z");

    private final MerchantRepository repository = mock(MerchantRepository.class);
    private final MerchantPasswordHasher hasher = mock(MerchantPasswordHasher.class);
    private final MerchantRegistrationService service =
            new MerchantRegistrationService(repository, hasher, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(hasher.hash(anyString())).thenReturn("hashed-password");
        when(repository.saveAndFlush(any(Merchant.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static RegisterMerchantRequest validRequest() {
        return new RegisterMerchantRequest("  Lanka Gifts ", "PV-10001", "Nimal Perera",
                "Gifts@Example.com", "077 123 4567", "12 Main Street, Colombo", "secret@123");
    }

    private static Merchant merchant(long id, MerchantStatus status) {
        Merchant m = new Merchant();
        m.setId(id);
        m.setBusinessName("Lanka Gifts");
        m.setStatus(status);
        if (status == MerchantStatus.REJECTED) m.setRejectionReason("Invalid registration number");
        return m;
    }

    private static MerchantApiException expectError(Runnable action) {
        return assertThrows(MerchantApiException.class, action::run);
    }

    // ------------------------------------------------------------ registration

    @Test
    void registerStoresPendingMerchantWithHashedPassword() {
        Merchant saved = service.register(validRequest());

        assertEquals(MerchantStatus.PENDING, saved.getStatus());
        assertEquals("hashed-password", saved.getPasswordHash());
        assertNotEquals("secret@123", saved.getPasswordHash());
        verify(hasher).hash("secret@123");
        assertEquals(NOW, saved.getSubmittedAt());
        assertNull(saved.getReviewedAt());
    }

    @Test
    void registerTrimsAndNormalizesEmailAndPhone() {
        Merchant saved = service.register(validRequest());

        assertEquals("Lanka Gifts", saved.getBusinessName());
        assertEquals("gifts@example.com", saved.getEmail());
        assertEquals("0771234567", saved.getPhone());
    }

    @Test
    void registerRejectsMissingFieldsWithFieldErrors() {
        MerchantApiException ex = expectError(() -> service.register(
                new RegisterMerchantRequest(" ", null, "", null, null, "  ", null)));

        assertEquals(422, ex.getStatus().value());
        assertTrue(ex.getFieldErrors().keySet().containsAll(List.of(
                "businessName", "registrationNo", "contactName", "email", "phone", "address", "password")));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void registerRejectsNullBody() {
        MerchantApiException ex = expectError(() -> service.register(null));

        assertEquals(422, ex.getStatus().value());
        assertTrue(ex.getFieldErrors().containsKey("businessName"));
    }

    @Test
    void registerRejectsInvalidEmailPhoneAndWeakPassword() {
        MerchantApiException ex = expectError(() -> service.register(new RegisterMerchantRequest(
                "Lanka Gifts", "PV-10001", "Nimal", "not-an-email", "12345", "12 Main Street", "short")));

        assertEquals(422, ex.getStatus().value());
        assertEquals("Enter a valid email address.", ex.getFieldErrors().get("email"));
        assertEquals("Enter a 10-digit number like 0771234567.", ex.getFieldErrors().get("phone"));
        assertTrue(ex.getFieldErrors().containsKey("password"));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void registerRejectsPasswordWithoutDigits() {
        MerchantApiException ex = expectError(() -> service.register(new RegisterMerchantRequest(
                "Lanka Gifts", "PV-10001", "Nimal", "gifts@example.com", "0771234567", "12 Main Street", "onlyletters")));

        assertEquals(Set.of("password"), ex.getFieldErrors().keySet());
    }

    @Test
    void registerRejectsDuplicateEmail() {
        when(repository.existsByEmailIgnoreCase("gifts@example.com")).thenReturn(true);

        MerchantApiException ex = expectError(() -> service.register(validRequest()));

        assertEquals(409, ex.getStatus().value());
        assertTrue(ex.getMessage().toLowerCase().contains("email"));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void registerRejectsDuplicateRegistrationNumber() {
        when(repository.existsByRegistrationNoIgnoreCase("PV-10001")).thenReturn(true);

        MerchantApiException ex = expectError(() -> service.register(validRequest()));

        assertEquals(409, ex.getStatus().value());
        assertTrue(ex.getMessage().toLowerCase().contains("registration"));
    }

    @Test
    void registerTreatsConcurrentDuplicateAsConflict() {
        when(repository.saveAndFlush(any(Merchant.class))).thenThrow(new DataIntegrityViolationException("unique"));

        MerchantApiException ex = expectError(() -> service.register(validRequest()));

        assertEquals(409, ex.getStatus().value());
    }

    // ------------------------------------------------------------ admin list / approve / reject

    @Test
    void listReturnsApplicationsWithRequestedStatus() {
        when(repository.findByStatusOrderBySubmittedAtDesc(MerchantStatus.PENDING))
                .thenReturn(List.of(merchant(1, MerchantStatus.PENDING)));

        assertEquals(1, service.list(MerchantStatus.PENDING).size());
    }

    @Test
    void approveMovesPendingApplicationToApproved() {
        Merchant pending = merchant(7, MerchantStatus.PENDING);
        when(repository.findById(7L)).thenReturn(Optional.of(pending));

        Merchant approved = service.approve(7L, "admin");

        assertEquals(MerchantStatus.APPROVED, approved.getStatus());
        assertEquals("admin", approved.getReviewedBy());
        assertEquals(NOW, approved.getReviewedAt());
        assertNull(approved.getRejectionReason());
    }

    @Test
    void approveRejectsUnknownApplication() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        MerchantApiException ex = expectError(() -> service.approve(99L, "admin"));

        assertEquals(404, ex.getStatus().value());
        assertEquals("MERCHANT_NOT_FOUND", ex.getCode());
    }

    @Test
    void approveRejectsAlreadyReviewedApplication() {
        Merchant rejected = merchant(7, MerchantStatus.REJECTED);
        when(repository.findById(7L)).thenReturn(Optional.of(rejected));

        MerchantApiException ex = expectError(() -> service.approve(7L, "admin"));

        assertEquals(409, ex.getStatus().value());
        assertEquals(MerchantStatus.REJECTED, rejected.getStatus());
    }

    @Test
    void rejectRequiresReason() {
        MerchantApiException ex = expectError(() -> service.reject(7L, "   ", "admin"));

        assertEquals(422, ex.getStatus().value());
        assertTrue(ex.getFieldErrors().containsKey("reason"));
        verify(repository, never()).findById(any());
    }

    @Test
    void rejectStoresTrimmedReason() {
        Merchant pending = merchant(7, MerchantStatus.PENDING);
        when(repository.findById(7L)).thenReturn(Optional.of(pending));

        Merchant rejected = service.reject(7L, "  Invalid registration number ", "admin");

        assertEquals(MerchantStatus.REJECTED, rejected.getStatus());
        assertEquals("Invalid registration number", rejected.getRejectionReason());
        assertEquals("admin", rejected.getReviewedBy());
        assertEquals(NOW, rejected.getReviewedAt());
    }

    @Test
    void rejectRefusesAlreadyApprovedApplication() {
        Merchant approved = merchant(7, MerchantStatus.APPROVED);
        when(repository.findById(7L)).thenReturn(Optional.of(approved));

        MerchantApiException ex = expectError(() -> service.reject(7L, "Changed my mind", "admin"));

        assertEquals(409, ex.getStatus().value());
        assertEquals(MerchantStatus.APPROVED, approved.getStatus());
    }

    // ------------------------------------------------------------ unapproved merchant is blocked

    @Test
    void pendingMerchantIsBlocked() {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant(7, MerchantStatus.PENDING)));

        assertFalse(service.canUseMerchantApi(7L));
        MerchantApiException ex = expectError(() -> service.assertCanUseMerchantApi(7L));
        assertEquals(403, ex.getStatus().value());
        assertEquals("MERCHANT_NOT_APPROVED", ex.getCode());
        assertTrue(ex.getMessage().contains("under review"));
    }

    @Test
    void rejectedMerchantIsBlockedWithReason() {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant(7, MerchantStatus.REJECTED)));

        assertFalse(service.canUseMerchantApi(7L));
        MerchantApiException ex = expectError(() -> service.assertCanUseMerchantApi(7L));
        assertEquals(403, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("Invalid registration number"));
    }

    @Test
    void unknownMerchantIsBlocked() {
        when(repository.findById(42L)).thenReturn(Optional.empty());

        assertFalse(service.canUseMerchantApi(42L));
        assertFalse(service.canUseMerchantApi(null));
        assertEquals(403, expectError(() -> service.assertCanUseMerchantApi(42L)).getStatus().value());
    }

    @Test
    void approvedMerchantIsAllowed() {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant(7, MerchantStatus.APPROVED)));

        assertTrue(service.canUseMerchantApi(7L));
        assertDoesNotThrow(() -> service.assertCanUseMerchantApi(7L));
    }
}
