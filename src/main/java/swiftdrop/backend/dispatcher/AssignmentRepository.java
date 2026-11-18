package swiftdrop.backend.dispatcher;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AssignmentRepository extends JpaRepository<Assignment, Long> {

    Optional<Assignment> findByParcelIdAndActiveTrue(Long parcelId);

    List<Assignment> findByActiveTrue();

    List<Assignment> findByCourierIdAndActiveTrue(Long courierId);
}