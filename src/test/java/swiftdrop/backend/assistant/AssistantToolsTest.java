package swiftdrop.backend.assistant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.Role;
import swiftdrop.backend.deliveryrequest.ConfiguredDeliveryPricing;
import swiftdrop.backend.tracking.TrackingQueryService;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssistantToolsTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ConfiguredDeliveryPricing> pricing = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<TrackingQueryService> tracking = mock(ObjectProvider.class);
    private final AssistantTools tools = new AssistantTools(pricing, tracking, mock(JdbcTemplate.class));

    private final AuthUser customer = new AuthUser("5", "c@swiftdrop.test", "Customer", Role.CUSTOMER, null);
    private final AuthUser dispatcher = new AuthUser("2", "d@swiftdrop.test", "Dispatcher", Role.DISPATCHER, null);

    private static List<String> names(List<Map<String, Object>> declarations) {
        return declarations.stream().map(d -> (String) d.get("name")).toList();
    }

    @Test
    void onlyCustomersGetTheirDeliveryList() {
        assertThat(names(tools.declarations(customer))).contains(AssistantTools.MY_DELIVERIES);
        assertThat(names(tools.declarations(dispatcher))).doesNotContain(AssistantTools.MY_DELIVERIES)
                .contains(AssistantTools.ESTIMATE, AssistantTools.TRACK, AssistantTools.AREAS);
        assertThat(tools.execute(AssistantTools.MY_DELIVERIES, Map.of(), dispatcher)).containsKey("error");
    }

    @Test
    @SuppressWarnings("unchecked")
    void areaCheckUsesExactConfiguredAreasOnly() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Object>>any()))
                .thenReturn(List.of(new java.util.LinkedHashMap<>(Map.of("zone", "Colombo", "areas", List.of("Colombo 03", "Dehiwala")))));
        AssistantTools withZones = new AssistantTools(pricing, tracking, jdbc);

        assertThat(withZones.execute(AssistantTools.AREAS, Map.of("place", "dehiwala"), customer))
                .containsEntry("served", true).containsEntry("zone", "Colombo");
        assertThat(withZones.execute(AssistantTools.AREAS, Map.of("place", "Moratuwa"), customer))
                .containsEntry("served", false).containsKey("note");
    }

    @Test
    void timesAreShownInSriLankaTime() {
        assertThat(AssistantTools.colombo(java.time.Instant.parse("2026-11-20T08:07:00Z")))
                .isEqualTo("20 Nov 2026, 1:37 PM Sri Lanka time");
    }

    @Test
    void missingWeightAsksForIt() {
        assertThat(tools.execute(AssistantTools.ESTIMATE, Map.of("pickup", "Colombo", "dropoff", "Kandy"), customer))
                .containsKey("error");
    }

    @Test
    void unavailableServicesReturnErrorsInsteadOfThrowing() {
        when(pricing.getIfAvailable()).thenReturn(null);
        when(tracking.getIfAvailable()).thenReturn(null);

        assertThat(tools.execute(AssistantTools.ESTIMATE,
                Map.of("pickup", "Colombo", "dropoff", "Kandy", "weightKg", 2), customer)).containsKey("error");
        assertThat(tools.execute(AssistantTools.TRACK, Map.of("trackingNumber", "SD-1"), customer)).containsKey("error");
        assertThat(tools.execute("delete_everything", Map.of(), customer)).containsKey("error");
    }
}
