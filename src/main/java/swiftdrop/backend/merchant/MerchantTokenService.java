package swiftdrop.backend.merchant;

import org.springframework.stereotype.Service;
import swiftdrop.backend.merchant.registration.MerchantRegistrationService;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MerchantTokenService {

    private static final Duration TTL = Duration.ofHours(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    private record TokenInfo(Long merchantId, Instant expiresAt) {}

    public record IssuedToken(String accessToken, String tokenType, long expiresIn) {}

    private final ApiKeyService apiKeyService;
    private final MerchantRegistrationService registrationService;
    private final Map<String, TokenInfo> tokens = new ConcurrentHashMap<>();

    public MerchantTokenService(ApiKeyService apiKeyService,
                                MerchantRegistrationService registrationService) {
        this.apiKeyService = apiKeyService;
        this.registrationService = registrationService;
    }

    public Optional<IssuedToken> issue(String clientId, String clientSecret) {
        return apiKeyService.verify(clientId, clientSecret)
                // Approve nokarapu merchant kenekta token ekak denne na (Member 4)
                .filter(credential -> registrationService.canUseMerchantApi(credential.getMerchantId()))
                .map(credential -> {
                    byte[] buffer = new byte[32];
                    RANDOM.nextBytes(buffer);
                    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
                    tokens.put(token, new TokenInfo(credential.getMerchantId(), Instant.now().plus(TTL)));
                    return new IssuedToken(token, "Bearer", TTL.toSeconds());
                });
    }

    // Step 4 eke auth filter eka meka use karanawa
    public Optional<Long> resolveMerchantId(String token) {
        TokenInfo info = tokens.get(token);
        if (info == null) {
            return Optional.empty();
        }
        if (info.expiresAt().isBefore(Instant.now())) {
            tokens.remove(token);
            return Optional.empty();
        }
        return Optional.of(info.merchantId());
    }
}