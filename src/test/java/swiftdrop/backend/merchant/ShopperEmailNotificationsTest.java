package swiftdrop.backend.merchant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopperEmailNotificationsTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> noMail = mock(ObjectProvider.class);

    private ShopperEmailNotifications service() {
        return new ShopperEmailNotifications(jdbc, noMail, "", "http://localhost:5173", Runnable::run);
    }

    private static ParcelStatusChanged event(String status) {
        return new ParcelStatusChanged(UUID.randomUUID(), 7L, "SD-ABC1234567", null, status, "courier", Instant.now());
    }

    @Test
    void everyDeliveryStatusHasAShopperEmail() {
        for (String s : List.of("CREATED", "PICKED_UP", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED", "FAILED", "CANCELLED")) {
            assertThat(ShopperEmailNotifications.content(s, "Demo Mart", "DM-1234")).as(s).isNotNull();
        }
        assertThat(ShopperEmailNotifications.content("PENDING", "Demo Mart", "DM-1234")).isNull();
        assertThat(ShopperEmailNotifications.content("PICKED_UP", "Demo Mart", "DM-1234").subject())
                .isEqualTo("Demo Mart order DM-1234: picked up by SwiftDrop");
    }

    @Test
    void emailHasTheTrackingLinkAndEscapesShopperText() {
        String html = ShopperEmailNotifications.html(ShopperEmailNotifications.content("DELIVERED", "Demo Mart", "DM-1"),
                "<Kamal>", "Demo Mart", "SD-ABC1234567", "http://localhost:5173", List.of());
        assertThat(html).contains("http://localhost:5173/track/SD-ABC1234567").contains("&lt;Kamal&gt;").doesNotContain("<Kamal>");
    }

    @Test
    void logsTheEmailWhenNoMailAccountIsConfigured() {
        when(jdbc.queryForList(anyString(), eq(7L))).thenReturn(List.of(Map.of(
                "recipient_email", "kamal@example.com", "recipient_name", "Kamal",
                "external_reference", "DM-1234", "business_name", "Demo Mart")));
        when(jdbc.update(contains("INSERT INTO shopper_email_notifications"), any(Object[].class))).thenReturn(1);

        service().onStatusChanged(event("PICKED_UP"));

        verify(jdbc).update(contains("INSERT INTO shopper_email_notifications"),
                eq(7L), eq("SD-ABC1234567"), eq("kamal@example.com"), eq("PICKED_UP"), eq("Demo Mart order DM-1234: picked up by SwiftDrop"));
        verify(jdbc).update(contains("SET result"), eq("LOGGED"), eq(7L), eq("PICKED_UP"));
    }

    @Test
    void everyEmailShowsTheFullProgressSoFar() {
        Instant t = Instant.parse("2026-11-21T08:00:00Z");
        var steps = ShopperEmailNotifications.steps(List.of(
                new ShopperEmailNotifications.HistoryEntry("CREATED", t),
                new ShopperEmailNotifications.HistoryEntry("PICKED_UP", t.plusSeconds(600))), t.minusSeconds(600), "PICKED_UP");
        assertThat(steps).extracting(ShopperEmailNotifications.Step::label).containsExactly(
                "Order received", "Booked with SwiftDrop", "Picked up", "In transit", "Out for delivery", "Delivered");
        assertThat(steps).extracting(ShopperEmailNotifications.Step::done).containsExactly(true, true, true, false, false, false);
        assertThat(steps.get(2).time()).isEqualTo("21 Nov, 1:40 PM");

        var failed = ShopperEmailNotifications.steps(List.of(new ShopperEmailNotifications.HistoryEntry("FAILED", t)), t, "FAILED");
        assertThat(failed.get(failed.size() - 1).label()).isEqualTo("Delivery attempt failed");
    }

    @Test
    void orderConfirmationIsSentWhenTheShopperGaveAnEmail() {
        when(jdbc.queryForList(contains("business_name FROM merchants"), eq(String.class), eq(3L))).thenReturn(List.of("Demo Mart"));
        MerchantOrder order = new MerchantOrder();
        order.setMerchantId(3L);
        order.setTrackingNumber("SD-ABC1234567");
        order.setExternalReference("DM-1234");
        order.setRecipientName("Kamal");
        order.setRecipientEmail("kamal@example.com");

        service().orderReceived(order);

        verify(jdbc).queryForList(contains("business_name FROM merchants"), eq(String.class), eq(3L));
    }

    @Test
    void ordersWithoutAnEmailAreSkipped() {
        when(jdbc.queryForList(anyString(), eq(7L))).thenReturn(List.of());
        service().onStatusChanged(event("DELIVERED"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
