package swiftdrop.backend.livelocation;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.util.List;
import java.util.Set;

/**
 * Courier "Pickups & Drops": stop details with navigation targets and contacts, pickup trips,
 * GPS sharing during a trip and the courier's vehicle details. RbacFilter: COURIER only.
 */
@RestController
@RequestMapping("/api/v1/courier/map")
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierMapController {

    public record LocationUpdate(Double latitude, Double longitude, Double accuracy) {}

    public record ProfileUpdate(String phone, String vehicleType, String vehicleNumber) {}

    static final Set<String> VEHICLES = Set.of("Motorbike", "Three-wheeler", "Car", "Van", "Lorry", "Bicycle");

    private final LiveLocationStore store;
    private final PickupTripService trips;

    public CourierMapController(LiveLocationStore store, PickupTripService trips) {
        this.store = store;
        this.trips = trips;
    }

    @GetMapping("/stops")
    public List<LiveLocationStore.CourierStop> stops(HttpServletRequest request) {
        return store.activeStops(courierId(request));
    }

    @PostMapping("/stops/{deliveryId}/start-trip")
    public LiveLocationStore.CourierStop startTrip(@PathVariable long deliveryId, HttpServletRequest request) {
        return trips.start(courierId(request), deliveryId);
    }

    @PostMapping("/stops/{deliveryId}/end-trip")
    public ResponseEntity<Void> endTrip(@PathVariable long deliveryId, HttpServletRequest request) {
        trips.end(courierId(request), deliveryId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/location")
    public ResponseEntity<Void> share(@RequestBody LocationUpdate body, HttpServletRequest request) {
        long courierId = courierId(request);
        if (body == null || !valid(body.latitude(), -90, 90) || !valid(body.longitude(), -180, 180)
                || (body.accuracy() != null && (body.accuracy().isNaN() || body.accuracy() < 0))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send a valid latitude and longitude.");
        }
        store.saveLocation(courierId, body.latitude(), body.longitude(), body.accuracy());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/location")
    public ResponseEntity<Void> stopSharing(HttpServletRequest request) {
        store.clearLocation(courierId(request));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/profile")
    public LiveLocationStore.CourierProfile profile(HttpServletRequest request) {
        return store.profile(courierId(request));
    }

    @PutMapping("/profile")
    public LiveLocationStore.CourierProfile saveProfile(@RequestBody ProfileUpdate body, HttpServletRequest request) {
        long courierId = courierId(request);
        String phone = clean(body == null ? null : body.phone(), 20);
        String vehicleType = clean(body == null ? null : body.vehicleType(), 30);
        String vehicleNumber = clean(body == null ? null : body.vehicleNumber(), 20);
        if (phone != null && !phone.matches("^[0-9+ ]{9,20}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid phone number, e.g. 0771234567.");
        }
        if (vehicleType != null && !VEHICLES.contains(vehicleType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a vehicle type from the list.");
        }
        store.saveProfile(courierId, phone, vehicleType, vehicleNumber == null ? null : vehicleNumber.toUpperCase());
        return store.profile(courierId);
    }

    private long courierId(HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.COURIER);
        return store.courierId(user.id()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No courier profile is linked to this account."));
    }

    static boolean valid(Double value, double min, double max) {
        return value != null && !value.isNaN() && value >= min && value <= max;
    }

    static String clean(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }
}
