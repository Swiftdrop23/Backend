package swiftdrop.backend.livelocation;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RecipientEmailAlertsTest {

    @Test
    void savesTheRecipientEmailAndRejectsABadOne() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RecipientAlerts alerts = new RecipientAlerts(jdbc, "", "");
        alerts.save(5L, new RecipientAlerts.Settings(true, false, true, " nimal@example.com "));
        verify(jdbc).update(contains("recipient_email"), eq(5L), eq(true), eq(false), eq(true), eq("nimal@example.com"));
        assertThatThrownBy(() -> alerts.save(5L, new RecipientAlerts.Settings(true, false, false, "not-an-email")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void emailHasTheTrackingLinkAndAFriendlySubject() {
        assertThat(RecipientAlerts.subject("OUT_FOR_DELIVERY", "SD-1")).isEqualTo("Your parcel SD-1 is out for delivery today");
        assertThat(RecipientAlerts.emailHtml("<Nimal>", "Your parcel SD-1 has been delivered.", "SD-1", "http://localhost:5173"))
                .contains("http://localhost:5173/track/SD-1").contains("&lt;Nimal&gt;");
    }
}
