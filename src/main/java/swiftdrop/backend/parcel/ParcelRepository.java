package swiftdrop.backend.parcel;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ParcelRepository extends JpaRepository<Parcel, Long> {
    Optional<Parcel> findByTrackingNumber(String trackingNumber);

    @Query(value = "SELECT p.* FROM parcels p WHERE NOT EXISTS "
            + "(SELECT 1 FROM parcel_confirmations c WHERE c.parcel_id=p.id) ORDER BY p.id", nativeQuery = true)
    java.util.List<Parcel> findAllLegacy();

    @Query(value = "SELECT p.* FROM parcels p WHERE p.tracking_number=:tracking AND NOT EXISTS "
            + "(SELECT 1 FROM parcel_confirmations c WHERE c.parcel_id=p.id)", nativeQuery = true)
    Optional<Parcel> findLegacyTracking(@Param("tracking") String tracking);

    @Query(value = "SELECT p.* FROM parcels p JOIN parcel_confirmations c ON c.parcel_id=p.id "
            + "JOIN delivery_quotes q ON q.id=c.quote_id WHERE q.customer_id=:owner ORDER BY p.id", nativeQuery = true)
    java.util.List<Parcel> findAllOwned(@Param("owner") String owner);

    @Query(value = "SELECT p.* FROM parcels p JOIN parcel_confirmations c ON c.parcel_id=p.id "
            + "JOIN delivery_quotes q ON q.id=c.quote_id WHERE q.customer_id=:owner AND p.tracking_number=:tracking", nativeQuery = true)
    Optional<Parcel> findOwnedTracking(@Param("owner") String owner, @Param("tracking") String tracking);
}
