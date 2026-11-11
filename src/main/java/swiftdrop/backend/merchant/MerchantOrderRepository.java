package swiftdrop.backend.merchant;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MerchantOrderRepository extends JpaRepository<MerchantOrder, Long> {
    List<MerchantOrder> findByMerchantIdOrderByCreatedAtDesc(Long merchantId);
}