package swiftdrop.backend.merchant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class ApiKeyService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApiCredentialRepository repository;

    public ApiKeyService(ApiCredentialRepository repository) {
        this.repository = repository;
    }

    public record GeneratedCredential(Long id, String clientId, String clientSecret) {}

    public GeneratedCredential generate(Long merchantId) {
        String clientId = "sd_" + randomToken(12);
        String clientSecret = randomToken(32);

        ApiCredential credential = new ApiCredential();
        credential.setMerchantId(merchantId);
        credential.setClientId(clientId);
        credential.setClientSecretHash(hash(clientSecret));
        repository.save(credential);

        // plain secret eka return wenne meka parak witharai, DB eke thiyenne hash eka
        return new GeneratedCredential(credential.getId(), clientId, clientSecret);
    }

    public List<ApiCredential> listForMerchant(Long merchantId) {
        return repository.findByMerchantId(merchantId);
    }

    @Transactional
    public boolean revoke(Long id) {
        Optional<ApiCredential> found = repository.findById(id);
        if (found.isEmpty()) {
            return false;
        }
        found.get().setActive(false);
        return true;
    }

    // Dawasa 3 eke token endpoint eka me method eka use karanawa
    public Optional<ApiCredential> verify(String clientId, String clientSecret) {
        return repository.findByClientId(clientId)
                .filter(ApiCredential::isActive)
                .filter(c -> MessageDigest.isEqual(
                        c.getClientSecretHash().getBytes(StandardCharsets.UTF_8),
                        hash(clientSecret).getBytes(StandardCharsets.UTF_8)));
    }

    private static String randomToken(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
    }

    private static String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}