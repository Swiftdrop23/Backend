package swiftdrop.backend.tracking;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;
import swiftdrop.backend.deliveryrequest.api.DeliveryAccess;
import swiftdrop.backend.tracking.TrackingStore.HistoryFilter;
import swiftdrop.backend.tracking.TrackingStore.OwnedParcel;
import swiftdrop.backend.tracking.TrackingStore.PublicParcel;
import swiftdrop.backend.tracking.api.TrackingApiErrors;
import swiftdrop.backend.tracking.api.TrackingController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TrackingControllerTests {
    private static final String OWNER = "customer-1";
    private static final Instant CREATED = Instant.parse("2026-10-27T08:00:00Z");

    private final TrackingStore store = mock(TrackingStore.class);
    private final StatusHistoryService history = mock(StatusHistoryService.class);

    private MockMvc mvc(CustomerIdentityProvider identity, boolean persistence) {
        var controller = new TrackingController(new TrackingQueryService(store, history), new DeliveryAccess(identity, persistence),
                new ReceiptPdfRenderer(java.time.Clock.systemUTC(), java.time.ZoneId.of("Asia/Colombo")));
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new TrackingApiErrors()).build();
    }

    private MockMvc signedIn() { return mvc(() -> new CustomerIdentityProvider.Authenticated(OWNER), true); }

    private static OwnedParcel owned(String tracking, String status) {
        return new OwnedParcel(7L, tracking, status, CREATED, "Colombo 03", "Kandy", "Kamala S.",
                new BigDecimal("2"), new BigDecimal("850.00"), "LKR");
    }

    // ---- public tracking ----

    @Test void publicTrackingReturnsStatusAndTimelineWithoutPersonalData() throws Exception {
        when(store.findByTrackingNumber("SD-000123")).thenReturn(Optional.of(new PublicParcel(7L, "SD-000123", "IN_TRANSIT")));
        when(history.findForParcel(7L)).thenReturn(List.of(new StatusHistoryEntry(null, "CREATED", "u1", null, CREATED)));

        mvc(CustomerIdentityProvider.Unauthenticated::new, false).perform(get("/api/v1/tracking/public/sd-000123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingNumber").value("SD-000123"))
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.timeline", hasSize(5)))
                .andExpect(jsonPath("$.timeline[2].current").value(true))
                .andExpect(jsonPath("$.recipientName").doesNotExist())
                .andExpect(jsonPath("$.courierName").doesNotExist())
                .andExpect(jsonPath("$.from").doesNotExist())
                .andExpect(jsonPath("$.to").doesNotExist())
                .andExpect(jsonPath("$.timeline[0].changedBy").doesNotExist());
    }

    @Test void publicTrackingUnknownNumberReturns404() throws Exception {
        when(store.findByTrackingNumber(anyString())).thenReturn(Optional.empty());
        mvc(CustomerIdentityProvider.Unauthenticated::new, false).perform(get("/api/v1/tracking/public/SD-999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PARCEL_NOT_FOUND"));
    }

    @Test void publicTrackingRejectsMalformedNumberWithoutQuerying() throws Exception {
        mvc(CustomerIdentityProvider.Unauthenticated::new, false).perform(get("/api/v1/tracking/public/SD 1;DROP"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(store);
    }

    // ---- details ----

    @Test void ownerSeesFullDetails() throws Exception {
        when(store.findOwned(OWNER, "SD-000123")).thenReturn(Optional.of(owned("SD-000123", "IN_TRANSIT")));
        when(history.findForParcel(7L)).thenReturn(List.of());

        signedIn().perform(get("/api/v1/tracking/parcels/SD-000123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("Colombo 03"))
                .andExpect(jsonPath("$.to").value("Kandy"))
                .andExpect(jsonPath("$.recipientName").value("Kamala S."))
                .andExpect(jsonPath("$.feeCurrency").value("LKR"))
                .andExpect(jsonPath("$.timeline", hasSize(5)));
    }

    @Test void detailsShowAssignedCourierName() throws Exception {
        when(store.findOwned(OWNER, "SD-000124")).thenReturn(Optional.of(new OwnedParcel(8L, "SD-000124", "PICKED_UP",
                CREATED, "Colombo 03", "Kandy", "Kamala S.", new BigDecimal("2"), new BigDecimal("850.00"), "LKR",
                "Demo Courier")));
        when(history.findForParcel(8L)).thenReturn(List.of());

        signedIn().perform(get("/api/v1/tracking/parcels/SD-000124"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courierName").value("Demo Courier"));
    }

    @Test void createdStepUsesBookingTimeWhenHistoryHasNoCreatedRow() throws Exception {
        when(store.findOwned(OWNER, "SD-000125")).thenReturn(Optional.of(owned("SD-000125", "CREATED")));
        when(history.findForParcel(7L)).thenReturn(List.of());

        signedIn().perform(get("/api/v1/tracking/parcels/SD-000125"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeline[0].at").value(notNullValue()));
    }

    @Test void anotherCustomersParcelLooksMissing() throws Exception {
        when(store.findOwned(eq(OWNER), anyString())).thenReturn(Optional.empty());
        signedIn().perform(get("/api/v1/tracking/parcels/SD-000555"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PARCEL_NOT_FOUND"));
        verify(store).findOwned(OWNER, "SD-000555");
        verifyNoInteractions(history);
    }

    @Test void detailsRequireSignIn() throws Exception {
        mvc(CustomerIdentityProvider.Unauthenticated::new, true).perform(get("/api/v1/tracking/parcels/SD-000123"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(store);
    }

    @Test void detailsUnavailableWhenPersistenceIsOff() throws Exception {
        mvc(() -> new CustomerIdentityProvider.Authenticated(OWNER), false).perform(get("/api/v1/tracking/parcels/SD-000123"))
                .andExpect(status().isServiceUnavailable());
        verifyNoInteractions(store);
    }

    // ---- receipt PDF ----

    @Test void ownerDownloadsReceiptPdf() throws Exception {
        when(store.findOwned(OWNER, "SD-000099")).thenReturn(Optional.of(owned("SD-000099", "DELIVERED")));
        when(history.findForParcel(7L)).thenReturn(List.of());

        byte[] body = signedIn().perform(get("/api/v1/tracking/parcels/SD-000099/receipt.pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Content-Disposition", containsString("SwiftDrop-receipt-SD-000099.pdf")))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsByteArray();
        org.junit.jupiter.api.Assertions.assertEquals("%PDF", new String(body, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test void receiptForAnotherCustomersParcelIsNotFound() throws Exception {
        when(store.findOwned(eq(OWNER), anyString())).thenReturn(Optional.empty());
        signedIn().perform(get("/api/v1/tracking/parcels/SD-000555/receipt.pdf"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PARCEL_NOT_FOUND"));
    }

    @Test void receiptRequiresSignIn() throws Exception {
        mvc(CustomerIdentityProvider.Unauthenticated::new, true).perform(get("/api/v1/tracking/parcels/SD-000099/receipt.pdf"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(store);
    }

    // ---- history ----

    @Test void historyUsesFilterAndReportsNextPage() throws Exception {
        when(store.listOwned(OWNER, HistoryFilter.DELIVERED, 3, 0))
                .thenReturn(List.of(owned("SD-000099", "DELIVERED"), owned("SD-000071", "DELIVERED"), owned("SD-000050", "DELIVERED")));

        signedIn().perform(get("/api/v1/tracking/history").param("filter", "delivered").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].trackingNumber").value("SD-000099"))
                .andExpect(jsonPath("$.items[0].from").value("Colombo 03"))
                .andExpect(jsonPath("$.items[0].recipientName").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test void historyDefaultsToAllFilter() throws Exception {
        when(store.listOwned(OWNER, HistoryFilter.ALL, 21, 0)).thenReturn(List.of());
        signedIn().perform(get("/api/v1/tracking/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test void historyRejectsUnknownFilterAndOversizedPage() throws Exception {
        signedIn().perform(get("/api/v1/tracking/history").param("filter", "lost")).andExpect(status().isBadRequest());
        signedIn().perform(get("/api/v1/tracking/history").param("size", "500")).andExpect(status().isBadRequest());
        verifyNoInteractions(store);
    }
}
