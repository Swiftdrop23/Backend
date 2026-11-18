package swiftdrop.backend.tracking.live;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Live tracking stream (Server-Sent Events). Sends the same public view as /public/{trackingNumber},
 * so it needs no login: the browser's EventSource cannot send an Authorization header.
 */
@RestController
@Profile("!worker")
@RequestMapping("/api/v1/tracking/live")
public class LiveTrackingController {
    private final LiveTrackingHub hub;

    public LiveTrackingController(LiveTrackingHub hub) { this.hub = hub; }

    @GetMapping("/{trackingNumber}")
    public ResponseEntity<?> stream(@PathVariable String trackingNumber, HttpServletResponse response) {
        return switch (hub.subscribe(trackingNumber)) {
            case LiveTrackingHub.Subscribed s -> {
                // Stop Nginx from buffering the stream.
                response.setHeader("X-Accel-Buffering", "no");
                yield ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.TEXT_EVENT_STREAM).body(s.emitter());
            }
            case LiveTrackingHub.NotFound n -> ResponseEntity.status(404).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("code", "PARCEL_NOT_FOUND", "message", "We could not find that parcel."));
            case LiveTrackingHub.Busy b -> ResponseEntity.status(503).header(HttpHeaders.RETRY_AFTER, "30")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("code", "LIVE_TRACKING_BUSY", "message", "Live updates are busy. The page will refresh instead."));
        };
    }
}
