package swiftdrop.backend.courier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.notification.ParcelStatusNotifications;
import swiftdrop.backend.tracking.StatusHistoryService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CourierParcelStatusBridgeTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final StatusHistoryService history = mock(StatusHistoryService.class);
    private final ParcelStatusNotifications notifications = mock(ParcelStatusNotifications.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<StatusHistoryService> historyProvider = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ParcelStatusNotifications> notificationProvider = mock(ObjectProvider.class);

    private CourierParcelStatusBridge bridge() {
        when(historyProvider.getIfAvailable()).thenReturn(history);
        when(notificationProvider.getIfAvailable()).thenReturn(notifications);
        return new CourierParcelStatusBridge(jdbc, historyProvider, notificationProvider);
    }

    private static CourierModels.StatusChanged event(CourierStatus from, CourierStatus to) {
        return new CourierModels.StatusChanged(7L, 42L, "SD-TEST-1", from, to, "3", Instant.parse("2026-11-20T10:00:00Z"));
    }

    @Test
    void mapsCourierStatusesToParcelStatuses() {
        assertThat(CourierParcelStatusBridge.parcelStatusFor(CourierStatus.PENDING)).isNull();
        assertThat(CourierParcelStatusBridge.parcelStatusFor(null)).isNull();
        assertThat(CourierParcelStatusBridge.parcelStatusFor(CourierStatus.PICKED_UP)).isEqualTo("PICKED_UP");
        assertThat(CourierParcelStatusBridge.parcelStatusFor(CourierStatus.OUT_FOR_DELIVERY)).isEqualTo("OUT_FOR_DELIVERY");
        assertThat(CourierParcelStatusBridge.parcelStatusFor(CourierStatus.DELIVERED)).isEqualTo("DELIVERED");
        assertThat(CourierParcelStatusBridge.parcelStatusFor(CourierStatus.FAILED)).isEqualTo("FAILED");
    }

    @Test
    void updatesParcelRecordsHistoryAndNotifiesCustomer() {
        when(jdbc.queryForList(eq("SELECT status FROM parcels WHERE id = ? FOR UPDATE"), eq(String.class), eq(42L)))
                .thenReturn(List.of("CREATED"));
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.contains("parcel_confirmations"), eq(String.class), eq(42L)))
                .thenReturn(List.of("5"));

        bridge().onCourierStatusChanged(event(CourierStatus.PENDING, CourierStatus.PICKED_UP));

        verify(jdbc).update("UPDATE parcels SET status = ? WHERE id = ?", "PICKED_UP", 42L);
        verify(history).record(42L, "SD-TEST-1", "CREATED", "PICKED_UP", "courier 3", null);
        verify(notifications).record(any(UUID.class), eq("SD-TEST-1"), eq("PICKED_UP"), eq("5"), isNull());
    }

    @Test
    void skipsNotificationWhenParcelHasNoCustomer() {
        when(jdbc.queryForList(eq("SELECT status FROM parcels WHERE id = ? FOR UPDATE"), eq(String.class), eq(42L)))
                .thenReturn(List.of("OUT_FOR_DELIVERY"));
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.contains("parcel_confirmations"), eq(String.class), eq(42L)))
                .thenReturn(List.of());

        bridge().onCourierStatusChanged(event(CourierStatus.OUT_FOR_DELIVERY, CourierStatus.FAILED));

        verify(jdbc).update("UPDATE parcels SET status = ? WHERE id = ?", "FAILED", 42L);
        verify(history).record(42L, "SD-TEST-1", "OUT_FOR_DELIVERY", "FAILED", "courier 3", null);
        verifyNoInteractions(notifications);
    }

    @Test
    void ignoresUnchangedOrMissingParcels() {
        when(jdbc.queryForList(eq("SELECT status FROM parcels WHERE id = ? FOR UPDATE"), eq(String.class), eq(42L)))
                .thenReturn(List.of("DELIVERED"));
        bridge().onCourierStatusChanged(event(CourierStatus.OUT_FOR_DELIVERY, CourierStatus.DELIVERED));

        when(jdbc.queryForList(eq("SELECT status FROM parcels WHERE id = ? FOR UPDATE"), eq(String.class), eq(42L)))
                .thenReturn(List.of());
        bridge().onCourierStatusChanged(event(CourierStatus.PENDING, CourierStatus.PICKED_UP));

        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(history, never()).record(anyLong(), anyString(), anyString(), anyString(), anyString(), any());
    }
}
