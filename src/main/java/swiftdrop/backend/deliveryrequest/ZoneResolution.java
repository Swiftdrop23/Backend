package swiftdrop.backend.deliveryrequest;

import java.util.Objects;

public sealed interface ZoneResolution permits ZoneResolution.Resolved,
        ZoneResolution.Unavailable, ZoneResolution.Unsupported {

    record Resolved(String pickupZone, String dropOffZone) implements ZoneResolution {

        public Resolved {
            if (pickupZone == null || pickupZone.isBlank() || dropOffZone == null || dropOffZone.isBlank()) {
                throw new IllegalArgumentException("Resolved pickup and drop-off zones are required");
            }
        }
    }

    record Unavailable() implements ZoneResolution {}

    enum Location {
        PICKUP,
        DROP_OFF
    }

    record Unsupported(Location location) implements ZoneResolution {

        public Unsupported {
            Objects.requireNonNull(location, "Unsupported location is required");
        }
    }
}
