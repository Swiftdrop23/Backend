package swiftdrop.backend.tracking.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import swiftdrop.backend.tracking.TrackingQueryService;
import swiftdrop.backend.tracking.TrackingQueryService.PublicTracking;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Keeps the open SSE connections per tracking number and pushes the public tracking view
 * (status + timeline, never personal data) whenever that parcel's status changes.
 */
public class LiveTrackingHub implements AutoCloseable {
    public static final String EVENT_NAME = "status";
    private static final Logger log = LoggerFactory.getLogger(LiveTrackingHub.class);

    private final TrackingQueryService tracking;
    private final Supplier<SseEmitter> emitterFactory;
    private final int maxConnections;
    private final int maxPerParcel;
    private final Map<String, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final AtomicInteger open = new AtomicInteger();
    private final ScheduledExecutorService heartbeat;

    public LiveTrackingHub(TrackingQueryService tracking, Duration timeout, Duration heartbeatEvery,
                           int maxConnections, int maxPerParcel) {
        this(tracking, () -> new SseEmitter(timeout.toMillis()), heartbeatEvery, maxConnections, maxPerParcel);
    }

    LiveTrackingHub(TrackingQueryService tracking, Supplier<SseEmitter> emitterFactory, Duration heartbeatEvery,
                    int maxConnections, int maxPerParcel) {
        this.tracking = tracking;
        this.emitterFactory = emitterFactory;
        this.maxConnections = maxConnections;
        this.maxPerParcel = maxPerParcel;
        this.heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "live-tracking-heartbeat");
            t.setDaemon(true);
            return t;
        });
        if (!heartbeatEvery.isZero()) {
            long ms = heartbeatEvery.toMillis();
            // A comment line keeps proxies (Nginx) from closing an idle stream.
            heartbeat.scheduleAtFixedRate(() -> broadcastAll(SseEmitter.event().comment("ping")), ms, ms, TimeUnit.MILLISECONDS);
        }
    }

    public sealed interface Subscription permits Subscribed, NotFound, Busy {}
    public record Subscribed(SseEmitter emitter) implements Subscription {}
    public record NotFound() implements Subscription {}
    public record Busy() implements Subscription {}

    /** Opens a stream and immediately sends the current status, so the page never shows stale data. */
    public Subscription subscribe(String trackingNumber) {
        var current = tracking.trackPublic(trackingNumber);
        if (current.isEmpty()) return new NotFound();
        String key = current.get().trackingNumber();

        Set<SseEmitter> existing = subscribers.get(key);
        if (open.get() >= maxConnections || (existing != null && existing.size() >= maxPerParcel)) return new Busy();

        SseEmitter emitter = emitterFactory.get();
        // compute() is atomic per key, so a concurrent remove() can never drop this new subscriber.
        subscribers.compute(key, (k, set) -> {
            Set<SseEmitter> target = set == null ? ConcurrentHashMap.newKeySet() : set;
            target.add(emitter);
            return target;
        });
        open.incrementAndGet();
        Runnable remove = () -> remove(key, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());

        send(key, emitter, current.get());
        return new Subscribed(emitter);
    }

    /** Called after a status change commits. Re-reads the parcel so subscribers get the full timeline. */
    public void publish(String trackingNumber) {
        if (trackingNumber == null) return;
        String key = trackingNumber.trim().toUpperCase();
        Set<SseEmitter> forParcel = subscribers.get(key);
        if (forParcel == null || forParcel.isEmpty()) return;
        tracking.trackPublic(key).ifPresent(view -> forParcel.forEach(emitter -> send(key, emitter, view)));
    }

    public int openConnections() { return open.get(); }

    private void send(String key, SseEmitter emitter, PublicTracking view) {
        try {
            emitter.send(SseEmitter.event().name(EVENT_NAME).data(view).reconnectTime(5_000));
            if (isFinal(view.status())) emitter.complete();
        } catch (IOException | IllegalStateException e) {
            // Client went away; drop it quietly.
            remove(key, emitter);
            emitter.completeWithError(e);
        }
    }

    private void broadcastAll(SseEmitter.SseEventBuilder event) {
        subscribers.forEach((key, emitters) -> emitters.forEach(emitter -> {
            try {
                emitter.send(event);
            } catch (IOException | IllegalStateException e) {
                remove(key, emitter);
            }
        }));
    }

    private void remove(String key, SseEmitter emitter) {
        subscribers.computeIfPresent(key, (k, set) -> {
            if (set.remove(emitter)) open.decrementAndGet();
            return set.isEmpty() ? null : set;
        });
    }

    /** Delivered, failed or cancelled parcels will not change again, so the stream is closed. */
    static boolean isFinal(String status) {
        return "DELIVERED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status);
    }

    @Override
    public void close() {
        heartbeat.shutdownNow();
        subscribers.values().forEach(set -> set.forEach(SseEmitter::complete));
        subscribers.clear();
        log.debug("Live tracking hub closed");
    }
}
