package swiftdrop.backend.deliveryrequest;

/**
 * Member 8 integration boundary. Resolve both locations against a consistent configuration
 * snapshot; distinguish missing configuration from a configured but unsupported location.
 * Implementations must return an explicit non-null outcome, never a guessed zone.
 */
@FunctionalInterface
public interface LocationZoneResolver {

    ZoneResolution resolve(String pickupLocation, String dropOffLocation);
}
