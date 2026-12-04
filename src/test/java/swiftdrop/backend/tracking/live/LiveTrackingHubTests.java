package swiftdrop.backend.tracking.live;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import swiftdrop.backend.tracking.StatusHistoryService;
import swiftdrop.backend.tracking.TrackingQueryService;
import swiftdrop.backend.tracking.TrackingStore;
import swiftdrop.backend.tracking.TrackingStore.PublicParcel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LiveTrackingHubTests {
    private final TrackingStore store = mock(TrackingStore.class);
    private final StatusHistoryService history = mock(StatusHistoryService.class);
    private final TrackingQueryService tracking = new TrackingQueryService(store, history);
    private final List<RecordingEmitter> emitters = new ArrayList<>();
    private LiveTrackingHub hub;

    /** Captures what would be written to the browser instead of needing a real HTTP connection. */
    static class RecordingEmitter extends SseEmitter {
        final List<String> sent = new CopyOnWriteArrayList<>();
        boolean completed;

        @Override
        public void send(SseEventBuilder builder) {
            StringBuilder text = new StringBuilder();
            Set<DataWithMediaType> parts = builder.build();
            parts.forEach(part -> text.append(part.getData()));
            sent.add(text.toString());
        }

        @Override
        public void complete() { completed = true; }
    }

    private LiveTrackingHub hub(int maxConnections, int maxPerParcel) {
        hub = new LiveTrackingHub(tracking, () -> {
            var e = new RecordingEmitter();
            emitters.add(e);
            return e;
        }, Duration.ZERO, maxConnections, maxPerParcel);
        return hub;
    }

    private void parcelIs(String status) {
        when(store.findByTrackingNumber("SD-000123")).thenReturn(Optional.of(new PublicParcel(7L, "SD-000123", status)));
    }

    @AfterEach void close() { if (hub != null) hub.close(); }

    @Test void subscribingSendsCurrentStatusImmediately() {
        parcelIs("IN_TRANSIT");
        var result = hub(10, 10).subscribe("sd-000123");

        assertInstanceOf(LiveTrackingHub.Subscribed.class, result);
        assertEquals(1, emitters.get(0).sent.size());
        assertTrue(emitters.get(0).sent.get(0).contains("event:status"));
        assertTrue(emitters.get(0).sent.get(0).contains("IN_TRANSIT"));
        assertEquals(1, hub.openConnections());
    }

    @Test void statusChangeIsPushedToEverySubscriberOfThatParcel() {
        parcelIs("IN_TRANSIT");
        hub(10, 10);
        hub.subscribe("SD-000123");
        hub.subscribe("SD-000123");

        parcelIs("OUT_FOR_DELIVERY");
        new LiveTrackingListeners(hub).onStatusChanged(
                new ParcelStatusChanged(null, 7L, "SD-000123", "IN_TRANSIT", "OUT_FOR_DELIVERY", "courier-1", null));

        for (RecordingEmitter e : emitters) {
            assertEquals(2, e.sent.size());
            assertTrue(e.sent.get(1).contains("OUT_FOR_DELIVERY"));
            assertFalse(e.completed);
        }
    }

    @Test void otherParcelsSubscribersAreNotTouched() {
        parcelIs("IN_TRANSIT");
        hub(10, 10).subscribe("SD-000123");
        hub.publish("SD-000999");
        assertEquals(1, emitters.get(0).sent.size());
        verify(store, never()).findByTrackingNumber("SD-000999");
    }

    @Test void deliveredParcelClosesTheStream() {
        parcelIs("OUT_FOR_DELIVERY");
        hub(10, 10).subscribe("SD-000123");
        parcelIs("DELIVERED");
        hub.publish("SD-000123");

        assertTrue(emitters.get(0).completed);
        assertTrue(emitters.get(0).sent.get(1).contains("DELIVERED"));
    }

    @Test void unknownParcelIsNotFoundAndOpensNothing() {
        when(store.findByTrackingNumber(anyString())).thenReturn(Optional.empty());
        assertInstanceOf(LiveTrackingHub.NotFound.class, hub(10, 10).subscribe("SD-999999"));
        assertTrue(emitters.isEmpty());
        assertEquals(0, hub.openConnections());
    }

    @Test void connectionLimitsReturnBusy() {
        parcelIs("IN_TRANSIT");
        hub(10, 1).subscribe("SD-000123");
        assertInstanceOf(LiveTrackingHub.Busy.class, hub.subscribe("SD-000123"));
        assertEquals(1, emitters.size());
    }

    @Test void streamCarriesNoPersonalData() {
        parcelIs("IN_TRANSIT");
        hub(10, 10).subscribe("SD-000123");
        String sent = emitters.get(0).sent.get(0);
        assertFalse(sent.contains("recipientName"));
        assertFalse(sent.contains("changedBy"));
    }
}
