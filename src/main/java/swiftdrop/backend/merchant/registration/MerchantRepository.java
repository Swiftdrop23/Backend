package swiftdrop.backend.merchant.registration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MerchantRepository extends JpaRepository<Merchant, Long> {

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRegistrationNoIgnoreCase(String registrationNo);

    List<Merchant> findByStatusOrderBySubmittedAtDesc(MerchantStatus status);
}
