package swiftdrop.backend.tracking.live;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import swiftdrop.backend.tracking.StatusHistoryService;
import swiftdrop.backend.tracking.TrackingQueryService;
import swiftdrop.backend.tracking.TrackingStore;
import swiftdrop.backend.tracking.TrackingStore.PublicParcel;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Live update test over HTTP: the stream opens, sends the current status, then pushes a change. */
class LiveTrackingControllerTests {
    private final TrackingStore store = mock(TrackingStore.class);
    private final StatusHistoryService history = mock(StatusHistoryService.class);
    private final LiveTrackingHub hub = new LiveTrackingHub(new TrackingQueryService(store, history),
            Duration.ofMinutes(1), Duration.ZERO, 10, 10);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LiveTrackingController(hub)).build();

    @AfterEach void close() { hub.close(); }

    private void parcelIs(String status) {
        when(store.findByTrackingNumber("SD-000123")).thenReturn(Optional.of(new PublicParcel(7L, "SD-000123", status)));
        when(history.findForParcel(7L)).thenReturn(List.of());
    }

    @Test void streamSendsCurrentStatusThenPushesChanges() throws Exception {
        parcelIs("IN_TRANSIT");
        MvcResult result = mvc.perform(get("/api/v1/tracking/live/SD-000123"))
                .andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn();

        String first = result.getResponse().getContentAsString();
        assertTrue(result.getResponse().getContentType().startsWith("text/event-stream"));
        assertTrue(first.contains("event:status"));
        assertTrue(first.contains("\"status\":\"IN_TRANSIT\""));

        parcelIs("OUT_FOR_DELIVERY");
        new LiveTrackingListeners(hub).onStatusChanged(
                new ParcelStatusChanged(null, 7L, "SD-000123", "IN_TRANSIT", "OUT_FOR_DELIVERY", null, null));

        String all = result.getResponse().getContentAsString();
        assertTrue(all.contains("\"status\":\"OUT_FOR_DELIVERY\""), all);
        assertFalse(all.contains("recipientName"));
    }

    @Test void unknownParcelReturns404Json() throws Exception {
        when(store.findByTrackingNumber(anyString())).thenReturn(Optional.empty());
        mvc.perform(get("/api/v1/tracking/live/SD-999999"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("PARCEL_NOT_FOUND")));
        assertEquals(0, hub.openConnections());
    }
}
