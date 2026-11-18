package swiftdrop.backend.tracking;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrackingTimelineTests {
    private static final Instant T1 = Instant.parse("2026-10-27T08:00:00Z");
    private static final Instant T2 = Instant.parse("2026-10-27T10:00:00Z");
    private static final Instant T3 = Instant.parse("2026-10-27T13:00:00Z");

    private static StatusHistoryEntry entry(String from, String to, Instant at) {
        return new StatusHistoryEntry(from, to, null, null, at);
    }

    @Test void inTransitParcelHasThreeReachedStepsWithTimes() {
        var steps = TrackingTimeline.build("IN_TRANSIT", List.of(
                entry(null, "CREATED", T1), entry("CREATED", "PICKED_UP", T2), entry("PICKED_UP", "IN_TRANSIT", T3)));

        assertEquals(5, steps.size());
        assertEquals(List.of(true, true, true, false, false), steps.stream().map(TrackingTimeline.Step::reached).toList());
        assertEquals(List.of(T1, T2, T3), steps.subList(0, 3).stream().map(TrackingTimeline.Step::at).toList());
        assertNull(steps.get(3).at());
        assertTrue(steps.get(2).current());
        assertFalse(steps.get(1).current());
        assertEquals("Out for Delivery", steps.get(3).label());
    }

    @Test void deliveredParcelHasEveryStepReached() {
        var steps = TrackingTimeline.build("DELIVERED", List.of(entry(null, "CREATED", T1), entry("CREATED", "DELIVERED", T3)));
        assertTrue(steps.stream().allMatch(TrackingTimeline.Step::reached));
        assertEquals(T3, steps.get(4).at());
        // Steps skipped in the history are reached but have no recorded time.
        assertNull(steps.get(2).at());
    }

    @Test void failedParcelStopsAtLastReachedStepAndAddsFailedStep() {
        var steps = TrackingTimeline.build("FAILED", List.of(entry(null, "CREATED", T1),
                entry("CREATED", "OUT_FOR_DELIVERY", T2), entry("OUT_FOR_DELIVERY", "FAILED", T3)));

        assertEquals(6, steps.size());
        assertEquals(List.of(true, true, true, true, false, true), steps.stream().map(TrackingTimeline.Step::reached).toList());
        var last = steps.get(5);
        assertEquals("FAILED", last.status());
        assertTrue(last.current());
        assertEquals(T3, last.at());
        assertTrue(steps.subList(0, 5).stream().noneMatch(TrackingTimeline.Step::current));
    }

    @Test void legacyPendingParcelWithoutHistoryShowsCreatedOnly() {
        var steps = TrackingTimeline.build("PENDING", List.of());
        assertTrue(steps.get(0).reached());
        assertTrue(steps.get(0).current());
        assertNull(steps.get(0).at());
        assertTrue(steps.subList(1, 5).stream().noneMatch(TrackingTimeline.Step::reached));
    }
}
