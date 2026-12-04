package swiftdrop.backend.livelocation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.notification.CustomerNotificationWriter;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PickupTripTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:30:00Z"), ZoneOffset.UTC);
    private final LiveLocationStore.CourierProfile kamal =
            new LiveLocationStore.CourierProfile("Kamal Silva", "0771234567", "Motorbike", "BAB-1234");

    private LiveLocationStore.CustomerView view(String courierStatus, boolean tripActive, Instant updatedAt) {
        return new LiveLocationStore.CustomerView(3L, "CREATED", courierStatus, "12 Galle Road, Colombo 03",
                new LiveLocationStore.Point(6.9, 79.85), tripActive, Instant.parse("2026-11-20T09:10:00Z"), kamal,
                updatedAt == null ? null : 6.91, updatedAt == null ? null : 79.86, 8.0, updatedAt);
    }

    private static LiveLocationStore.CourierStop stop(String status) {
        return new LiveLocationStore.CourierStop(7L, 0L, "SD-1", status, "Demo Customer", "0711111111",
                "12 Galle Road, Colombo 03", null, "Nimal", "0772222222", "45 Kandy Road, Kadawatha", null, false, "5");
    }

    @Test
    void customerTracksCourierOnlyDuringAnActivePickupTrip() {
        var live = CustomerCourierLocationController.toLiveView("SD-1",
                view("PENDING", true, Instant.parse("2026-11-20T09:29:00Z")), clock);
        assertThat(live.live()).isTrue();
        assertThat(live.courier().vehicleNumber()).isEqualTo("BAB-1234");
        assertThat(live.position().latitude()).isEqualTo(6.91);
        assertThat(live.message()).contains("Kamal Silva");

        var notStarted = CustomerCourierLocationController.toLiveView("SD-1",
                view("PENDING", false, Instant.parse("2026-11-20T09:29:00Z")), clock);
        assertThat(notStarted.live()).isFalse();
        assertThat(notStarted.courier()).isNull();
        assertThat(notStarted.position()).isNull();

        var pickedUp = CustomerCourierLocationController.toLiveView("SD-1",
                view("PICKED_UP", true, Instant.parse("2026-11-20T09:29:00Z")), clock);
        assertThat(pickedUp.live()).isFalse();
        assertThat(pickedUp.position()).isNull();
    }

    @Test
    void stalePositionIsHiddenButTripStaysLive() {
        var stale = CustomerCourierLocationController.toLiveView("SD-1",
                view("PENDING", true, Instant.parse("2026-11-20T09:00:00Z")), clock);
        assertThat(stale.live()).isTrue();
        assertThat(stale.position()).isNull();
        assertThat(stale.courier().name()).isEqualTo("Kamal Silva");
    }

    @Test
    @SuppressWarnings("unchecked")
    void startingATripNotifiesTheCustomerOnce() {
        LiveLocationStore store = mock(LiveLocationStore.class);
        CustomerNotificationWriter writer = mock(CustomerNotificationWriter.class);
        ObjectProvider<CustomerNotificationWriter> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(writer);
        when(store.stop(2L, 7L)).thenReturn(Optional.of(stop("PENDING")));
        when(store.startTrip(2L, 7L)).thenReturn(true, false);
        PickupTripService service = new PickupTripService(store, provider);

        service.start(2L, 7L);
        service.start(2L, 7L);

        verify(writer).recordStatus("5", "SD-1", PickupTripService.ON_THE_WAY);
    }

    @Test
    @SuppressWarnings("unchecked")
    void cannotStartATripAfterPickup() {
        LiveLocationStore store = mock(LiveLocationStore.class);
        CustomerNotificationWriter writer = mock(CustomerNotificationWriter.class);
        ObjectProvider<CustomerNotificationWriter> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(writer);
        when(store.stop(2L, 7L)).thenReturn(Optional.of(stop("PICKED_UP")));

        assertThatThrownBy(() -> new PickupTripService(store, provider).start(2L, 7L))
                .isInstanceOf(ResponseStatusException.class);
        verify(writer, never()).recordStatus(anyString(), anyString(), anyString());
    }

    @Test
    void recipientAlertMessagesAndMasking() {
        assertThat(RecipientAlerts.column("PICKED_UP")).isEqualTo("picked_up");
        assertThat(RecipientAlerts.column("IN_TRANSIT")).isNull();
        assertThat(RecipientAlerts.message("PICKED_UP", "SD-1", "Demo Customer"))
                .contains("SD-1").contains("from Demo Customer").contains("picked up");
        assertThat(RecipientAlerts.message("DELIVERED", "SD-1", null)).doesNotContain("from");
        assertThat(RecipientAlerts.mask("077 123 4567")).isEqualTo("077*****67");
    }

    @Test
    void validatesPinsAndProfileInput() {
        assertThat(CustomerCourierLocationController.toPoint(new CustomerCourierLocationController.Pin(6.9, 79.8))).isNotNull();
        assertThat(CustomerCourierLocationController.toPoint(new CustomerCourierLocationController.Pin(null, 79.8))).isNull();
        assertThatThrownBy(() -> CustomerCourierLocationController.toPoint(new CustomerCourierLocationController.Pin(95.0, 79.8)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(CourierMapController.clean("  bab-1234 ", 20)).isEqualTo("bab-1234");
        assertThat(CourierMapController.clean("  ", 20)).isNull();
        assertThat(CourierMapController.VEHICLES).contains("Motorbike", "Three-wheeler");
    }
}
