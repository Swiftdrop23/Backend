package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcDeliveryPricingConfigurationProviderTests {
    private static JdbcDeliveryPricingConfigurationProvider.Row zone(long id, String name, String area) {
        return new JdbcDeliveryPricingConfigurationProvider.Row(id, name, List.of(area), null, null, null, null, null);
    }

    private static JdbcDeliveryPricingConfigurationProvider.Row tariff(long ruleId, long zoneId, String size,
                                                                         String base, String perKg) {
        return new JdbcDeliveryPricingConfigurationProvider.Row(zoneId, "Kandy", List.of("Kandy"), ruleId, size,
                new BigDecimal(base), new BigDecimal(perKg), "LKR");
    }

    @Test
    void pricesAnActiveCoveredRouteFromTheDestinationTariffAndStoresARevision() {
        var snapshot = JdbcDeliveryPricingConfigurationProvider.snapshot(List.of(
                zone(1, "Colombo", "Colombo"),
                tariff(10, 2, "Small", "100", "20"),
                tariff(11, 2, "Medium", "120", "50"),
                tariff(12, 2, "Large", "200", "75"))).orElseThrow();
        var pricing = new ConfiguredDeliveryPricing(() -> java.util.Optional.of(snapshot));
        var request = new DeliveryQuoteRequest("14 Flower Road, Colombo", "7 Lake Road, Kandy",
                new DeliveryQuoteRequest.ParcelDetails(new BigDecimal("2.5"),
                        new DeliveryQuoteRequest.DimensionsCm(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)));

        ConfiguredDeliveryPricing.Calculation calculation = pricing.calculate(request);
        DeliveryQuoteResult.Quoted result = assertInstanceOf(DeliveryQuoteResult.Quoted.class, calculation.result());

        assertEquals(new BigDecimal("245.00"), result.price().quotedAmount());
        assertEquals("LKR", result.price().currency().getCurrencyCode());
        assertEquals("admin-zone-1", calculation.zones().pickupZone());
        assertEquals("admin-zone-2", calculation.zones().dropOffZone());
        assertTrue(calculation.revision().startsWith("admin-v5-"));
    }

    @Test
    void rejectsAmbiguousOrUncoveredAreasInsteadOfGuessingAZone() {
        var snapshot = JdbcDeliveryPricingConfigurationProvider.snapshot(List.of(
                zone(1, "Colombo", "Colombo"), zone(2, "Metro", "Colombo"),
                tariff(12, 2, "Small", "100", "20"))).orElseThrow();
        var pricing = new ConfiguredDeliveryPricing(() -> java.util.Optional.of(snapshot));
        var request = new DeliveryQuoteRequest("14 Flower Road, Colombo", "7 Lake Road, Kandy",
                new DeliveryQuoteRequest.ParcelDetails(BigDecimal.ONE,
                        new DeliveryQuoteRequest.DimensionsCm(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)));

        DeliveryQuoteResult.Unsupported result = assertInstanceOf(DeliveryQuoteResult.Unsupported.class, pricing.quote(request));

        assertEquals(DeliveryQuoteResult.UnsupportedReason.PICKUP_LOCATION, result.reason());
    }
}
