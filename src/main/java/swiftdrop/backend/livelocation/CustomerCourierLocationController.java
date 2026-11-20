package swiftdrop.backend.livelocation;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Customer side: saving exact map pins for a new parcel, and live courier tracking. The courier's
 * position and details are only returned while the courier's pickup trip for this parcel is active
 * (after the courier pressed "Start pickup" and before the parcel is picked up).
 */
@RestController
@RequestMapping("/api/v1/customer/parcels")
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CustomerCourierLocationController {

    /** A position older than this is treated as stale (the courier closed the page or lost signal). */
    static final Duration FRESH_FOR = Duration.ofMinutes(10);

    public record Pin(Double lat, Double lng) {}

    public record PinsRequest(Pin pickup, Pin dropoff) {}

    public record CourierPosition(double latitude, double longitude, Double accuracyM, String updatedAt) {}

    public record LiveView(String trackingNumber, boolean live, String status, String message, String pickupAddress,
                           LiveLocationStore.Point pickup, String tripStartedAt,
                           LiveLocationStore.CourierProfile courier, CourierPosition position) {}

    private final LiveLocationStore store;
    private final RecipientAlerts alerts;
    private final Clock clock;

    @Autowired
    public CustomerCourierLocationController(LiveLocationStore store, RecipientAlerts alerts) {
        this(store, alerts, Clock.systemUTC());
    }

    CustomerCourierLocationController(LiveLocationStore store, RecipientAlerts alerts, Clock clock) {
        this.store = store;
        this.alerts = alerts;
        this.clock = clock;
    }

    /** Which SMS updates the recipient gets, and the alerts already sent. */
    @GetMapping("/{trackingNumber}/recipient-alerts")
    public RecipientAlerts.View recipientAlerts(@PathVariable String trackingNumber, HttpServletRequest request) {
        return alerts.view(ownedParcel(trackingNumber, request));
    }

    @PutMapping("/{trackingNumber}/recipient-alerts")
    public RecipientAlerts.View saveRecipientAlerts(@PathVariable String trackingNumber,
                                                    @RequestBody RecipientAlerts.Settings body, HttpServletRequest request) {
        long parcelId = ownedParcel(trackingNumber, request);
        alerts.save(parcelId, body == null ? new RecipientAlerts.Settings(false, false, false) : body);
        return alerts.view(parcelId);
    }

    private long ownedParcel(String trackingNumber, HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.CUSTOMER);
        return store.ownedParcelId(user.id(), normalise(trackingNumber))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that parcel."));
    }

    @PutMapping("/{trackingNumber}/pins")
    public ResponseEntity<Void> savePins(@PathVariable String trackingNumber, @RequestBody PinsRequest body,
                                         HttpServletRequest request) {
        long parcelId = ownedParcel(trackingNumber, request);
        LiveLocationStore.Point pickup = toPoint(body == null ? null : body.pickup());
        LiveLocationStore.Point dropoff = toPoint(body == null ? null : body.dropoff());
        store.savePins(parcelId, pickup, dropoff);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{trackingNumber}/courier-location")
    public LiveView location(@PathVariable String trackingNumber, HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.CUSTOMER);
        String number = normalise(trackingNumber);
        LiveLocationStore.CustomerView view = store.customerView(user.id(), number)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that parcel."));
        return toLiveView(number, view, clock);
    }

    static LiveView toLiveView(String number, LiveLocationStore.CustomerView v, Clock clock) {
        String status = v.courierStatus() != null ? v.courierStatus() : v.parcelStatus();
        boolean tracking = v.tripActive() && "PENDING".equals(v.courierStatus());
        if (!tracking) {
            String message;
            if ("CANCELLED".equals(v.parcelStatus())) message = "This delivery was cancelled.";
            else if (v.courierStatus() == null) message = "A courier has not been assigned yet.";
            else if ("PENDING".equals(v.courierStatus()))
                message = "A courier is assigned. You will get a notification and can track them live when they start coming to pick up your parcel.";
            else message = "Your parcel has been picked up. Follow its progress in the timeline above.";
            return new LiveView(number, false, status, message, v.pickupAddress(), v.pickup(), null, null, null);
        }
        boolean fresh = v.latitude() != null && v.longitude() != null && v.updatedAt() != null
                && !v.updatedAt().isBefore(clock.instant().minus(FRESH_FOR));
        CourierPosition position = fresh
                ? new CourierPosition(v.latitude(), v.longitude(), v.accuracyM(), v.updatedAt().toString()) : null;
        String name = v.courier() == null || v.courier().name() == null ? "Your courier" : v.courier().name();
        String message = fresh ? name + " is on the way to pick up your parcel."
                : name + " is on the way. Their location will appear when their phone shares it.";
        Instant started = v.tripStartedAt();
        return new LiveView(number, true, status, message, v.pickupAddress(), v.pickup(),
                started == null ? null : started.toString(), v.courier(), position);
    }

    static LiveLocationStore.Point toPoint(Pin pin) {
        if (pin == null || pin.lat() == null || pin.lng() == null) return null;
        if (!CourierMapController.valid(pin.lat(), -90, 90) || !CourierMapController.valid(pin.lng(), -180, 180)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The map pin is not a valid location.");
        }
        return new LiveLocationStore.Point(pin.lat(), pin.lng());
    }

    private static String normalise(String trackingNumber) {
        return trackingNumber == null ? "" : trackingNumber.trim().toUpperCase(Locale.ROOT);
    }
}
