package swiftdrop.backend.merchant;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ApiCredentialRepository extends JpaRepository<ApiCredential, Long> {
    Optional<ApiCredential> findByClientId(String clientId);
    List<ApiCredential> findByMerchantId(Long merchantId);
}