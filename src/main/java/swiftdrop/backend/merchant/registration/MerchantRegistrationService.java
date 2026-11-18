package swiftdrop.backend.merchant.registration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class MerchantRegistrationService {

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern PHONE = Pattern.compile("^0\\d{9}$");

    private final MerchantRepository repository;
    private final MerchantPasswordHasher passwordHasher;
    private final Clock clock;

    public record RegisterMerchantRequest(String businessName, String registrationNo, String contactName,
                                          String email, String phone, String address, String password) {}

    @Autowired
    public MerchantRegistrationService(MerchantRepository repository, MerchantPasswordHasher passwordHasher) {
        this(repository, passwordHasher, Clock.systemUTC());
    }

    MerchantRegistrationService(MerchantRepository repository, MerchantPasswordHasher passwordHasher, Clock clock) {
        this.repository = repository;
        this.passwordHasher = passwordHasher;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- registration

    @Transactional
    public Merchant register(RegisterMerchantRequest request) {
        RegisterMerchantRequest r = request != null ? request
                : new RegisterMerchantRequest(null, null, null, null, null, null, null);

        String businessName = clean(r.businessName());
        String registrationNo = clean(r.registrationNo());
        String contactName = clean(r.contactName());
        String email = clean(r.email()).toLowerCase(Locale.ROOT);
        String phone = clean(r.phone()).replaceAll("\\s+", "");
        String address = clean(r.address());
        String password = r.password() == null ? "" : r.password();

        Map<String, String> errors = new LinkedHashMap<>();
        required(errors, "businessName", businessName, "Business name", 200);
        required(errors, "registrationNo", registrationNo, "Business registration number", 100);
        required(errors, "contactName", contactName, "Contact person", 200);
        required(errors, "email", email, "Business email", 254);
        required(errors, "phone", phone, "Business phone", 20);
        required(errors, "address", address, "Business address", 500);
        if (!errors.containsKey("email") && !EMAIL.matcher(email).matches()) {
            errors.put("email", "Enter a valid email address.");
        }
        if (!errors.containsKey("phone") && !PHONE.matcher(phone).matches()) {
            errors.put("phone", "Enter a 10-digit number like 0771234567.");
        }
        if (!isStrong(password)) {
            errors.put("password", "Use at least 8 characters with letters and numbers.");
        }
        if (!errors.isEmpty()) {
            throw MerchantApiException.validation(errors);
        }

        if (repository.existsByEmailIgnoreCase(email)) {
            throw MerchantApiException.conflict("A merchant with this email is already registered.");
        }
        if (repository.existsByRegistrationNoIgnoreCase(registrationNo)) {
            throw MerchantApiException.conflict("This business registration number is already registered.");
        }

        Merchant merchant = new Merchant();
        merchant.setBusinessName(businessName);
        merchant.setRegistrationNo(registrationNo);
        merchant.setContactName(contactName);
        merchant.setEmail(email);
        merchant.setPhone(phone);
        merchant.setAddress(address);
        merchant.setPasswordHash(passwordHasher.hash(password));
        merchant.setStatus(MerchantStatus.PENDING);
        merchant.setSubmittedAt(clock.instant());
        try {
            return repository.saveAndFlush(merchant);
        } catch (DataIntegrityViolationException raced) {
            // Unique indexes catch two simultaneous registrations with the same email / registration number.
            throw MerchantApiException.conflict("A merchant with this email or registration number is already registered.");
        }
    }

    // ---------------------------------------------------------------- admin review

    public List<Merchant> list(MerchantStatus status) {
        return repository.findByStatusOrderBySubmittedAtDesc(status);
    }

    @Transactional
    public Merchant approve(Long id, String reviewer) {
        Merchant merchant = find(id);
        if (merchant.getStatus() != MerchantStatus.PENDING) {
            throw MerchantApiException.alreadyReviewed(merchant.getStatus());
        }
        merchant.setStatus(MerchantStatus.APPROVED);
        merchant.setRejectionReason(null);
        merchant.setReviewedBy(reviewer);
        merchant.setReviewedAt(clock.instant());
        return merchant;
    }

    @Transactional
    public Merchant reject(Long id, String reason, String reviewer) {
        String cleanReason = clean(reason);
        if (cleanReason.isEmpty()) {
            throw MerchantApiException.validation(Map.of("reason", "A rejection reason is required."));
        }
        if (cleanReason.length() > 500) {
            throw MerchantApiException.validation(Map.of("reason", "Keep the reason under 500 characters."));
        }
        Merchant merchant = find(id);
        if (merchant.getStatus() != MerchantStatus.PENDING) {
            throw MerchantApiException.alreadyReviewed(merchant.getStatus());
        }
        merchant.setStatus(MerchantStatus.REJECTED);
        merchant.setRejectionReason(cleanReason);
        merchant.setReviewedBy(reviewer);
        merchant.setReviewedAt(clock.instant());
        return merchant;
    }

    // ---------------------------------------------------------------- access policy

    /** Only an APPROVED merchant may use merchant features (API keys, orders). */
    public boolean canUseMerchantApi(Long merchantId) {
        return merchantId != null && repository.findById(merchantId)
                .map(m -> m.getStatus() == MerchantStatus.APPROVED)
                .orElse(false);
    }

    /** Throws 403 MERCHANT_NOT_APPROVED unless the merchant is APPROVED. */
    public void assertCanUseMerchantApi(Long merchantId) {
        Merchant merchant = merchantId == null ? null : repository.findById(merchantId).orElse(null);
        if (merchant == null) {
            throw MerchantApiException.notApproved("Merchant account not found or not approved.");
        }
        switch (merchant.getStatus()) {
            case APPROVED -> { }
            case PENDING -> throw MerchantApiException.notApproved("Your merchant application is still under review.");
            case REJECTED -> throw MerchantApiException.notApproved("Your merchant application was rejected."
                    + (merchant.getRejectionReason() != null ? " Reason: " + merchant.getRejectionReason() : ""));
        }
    }

    // ---------------------------------------------------------------- helpers

    private Merchant find(Long id) {
        if (id == null) {
            throw MerchantApiException.notFound();
        }
        return repository.findById(id).orElseThrow(MerchantApiException::notFound);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static void required(Map<String, String> errors, String field, String value, String label, int max) {
        if (value.isEmpty()) {
            errors.put(field, label + " is required.");
        } else if (value.length() > max) {
            errors.put(field, label + " must be at most " + max + " characters.");
        }
    }

    private static boolean isStrong(String password) {
        return password.length() >= 8
                && password.chars().anyMatch(Character::isLetter)
                && password.chars().anyMatch(Character::isDigit);
    }
}
