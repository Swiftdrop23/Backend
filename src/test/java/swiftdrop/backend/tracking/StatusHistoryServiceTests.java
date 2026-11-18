package swiftdrop.backend.tracking;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StatusHistoryServiceTests {
    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final StatusHistoryService service = new StatusHistoryService(jdbc, Clock.fixed(NOW, ZoneOffset.UTC), events);

    @Test void recordSavesRowAndAnnouncesTheChange() {
        service.record(7L, "SD-000123", "PICKED_UP", "IN_TRANSIT", "courier-1", null);

        verify(jdbc).update(startsWith("INSERT INTO status_history"), eq(7L), eq("PICKED_UP"), eq("IN_TRANSIT"),
                eq("courier-1"), isNull(), any());
        verify(events).publishEvent(argThat((Object e) -> e instanceof ParcelStatusChanged c
                && c.trackingNo().equals("SD-000123") && c.newStatus().equals("IN_TRANSIT")
                && c.oldStatus().equals("PICKED_UP") && c.timestamp().equals(NOW) && c.eventId() != null));
    }

    @Test void unknownStatusIsRejectedBeforeAnythingIsSaved() {
        assertThrows(IllegalArgumentException.class, () -> service.record(7L, "SD-000123", null, "LOST", null, null));
        verifyNoInteractions(jdbc, events);
    }
}
