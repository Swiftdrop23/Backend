package swiftdrop.backend.merchant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MerchantOrderRepository extends JpaRepository<MerchantOrder, Long> {
    List<MerchantOrder> findByMerchantIdOrderByCreatedAtDesc(Long merchantId);
    Optional<MerchantOrder> findByIdAndMerchantId(Long id, Long merchantId);
}