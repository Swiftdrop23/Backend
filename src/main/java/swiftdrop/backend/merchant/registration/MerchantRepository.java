package swiftdrop.backend.merchant.registration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MerchantRepository extends JpaRepository<Merchant, Long> {

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRegistrationNoIgnoreCase(String registrationNo);

    List<Merchant> findByStatusOrderBySubmittedAtDesc(MerchantStatus status);

    /** Used by the shared sign-in (Member 1) so approved merchants can log in. */
    Optional<Merchant> findFirstByEmailIgnoreCase(String email);
}
