package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.DimensionsCm;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.ParcelDetails;
import swiftdrop.backend.pricing.PricingRules;
import swiftdrop.backend.pricing.PricingStrategy;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.pricing.ZoneQuoteRequest;
import swiftdrop.backend.pricing.ZoneWeightPricingStrategy;
import swiftdrop.backend.pricing.ZoneWeightRule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryQuoteServiceTests {

    // Addresses, zones, currency, rates, and measurements are synthetic test fixtures only.
    private static DimensionsCm dimensions() {
        return new DimensionsCm(new BigDecimal("25.5"), new BigDecimal("15"), new BigDecimal("10"));
    }

    private static DeliveryQuoteRequest request(String pickup, String dropOff, String weight) {
        return new DeliveryQuoteRequest(pickup, dropOff, new ParcelDetails(new BigDecimal(weight), dimensions()));
    }

    private static DeliveryQuoteRequest validRequest() {
        return request("Test pickup", "Test drop-off", "0.75");
    }

    private static PricingRules fixtureRules() {
        return new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP,
                List.of(new ZoneWeightRule("A", "B", BigDecimal.ZERO, BigDecimal.TEN,
                        new BigDecimal("1.00"), new BigDecimal("2.50"))));
    }

    private static LocationZoneResolver fixtureResolver() {
        return (pickup, dropOff) -> {
            if (!pickup.equals("Test pickup")) {
                return new ZoneResolution.Unsupported(ZoneResolution.Location.PICKUP);
            }
            if (!dropOff.equals("Test drop-off")) {
                return new ZoneResolution.Unsupported(ZoneResolution.Location.DROP_OFF);
            }
            return new ZoneResolution.Resolved("A", "B");
        };
    }

    @Test
    void resolvesAddressesAndCalculatesUsingRealStrategyWithFixtureRules() {
        DeliveryQuoteService service = new DeliveryQuoteService(fixtureResolver(),
                new ZoneWeightPricingStrategy(() -> Optional.of(fixtureRules())));

        DeliveryQuoteResult.Quoted result = assertInstanceOf(DeliveryQuoteResult.Quoted.class,
                service.quote(validRequest()));

        assertEquals(new BigDecimal("2.88"), result.price().quotedAmount());
        assertEquals(Currency.getInstance("USD"), result.price().currency());
    }

    @Test
    void passesAddressesUnchangedAndUsesResolvedZonesAndExactWeight() {
        AtomicReference<ZoneQuoteRequest> captured = new AtomicReference<>();
        LocationZoneResolver resolver = (pickup, dropOff) -> {
            assertEquals("  Test pickup  ", pickup);
            assertEquals("Test drop-off", dropOff);
            return new ZoneResolution.Resolved("Resolved pickup", "Resolved drop-off");
        };
        QuoteResult.Priced price = new QuoteResult.Priced(new BigDecimal("4.123"), Currency.getInstance("EUR"));
        PricingStrategy strategy = input -> {
            captured.set(input);
            return price;
        };
        DeliveryQuoteService service = new DeliveryQuoteService(resolver, strategy);

        DeliveryQuoteResult.Quoted result = assertInstanceOf(DeliveryQuoteResult.Quoted.class,
                service.quote(request("  Test pickup  ", "Test drop-off", "0.75000")));

        assertEquals(new ZoneQuoteRequest("Resolved pickup", "Resolved drop-off", new BigDecimal("0.75000")),
                captured.get());
        assertSame(price, result.price());
    }

    static Stream<Arguments> invalidRequests() {
        ParcelDetails parcel = validRequest().parcel();
        return Stream.of(
                Arguments.of(null, "request", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest(null, "Drop-off", parcel),
                        "pickupAddress", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest(" \t", "Drop-off", parcel),
                        "pickupAddress", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest("Pickup", null, parcel),
                        "dropoffAddress", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "", parcel),
                        "dropoffAddress", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off", null),
                        "parcel", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off", new ParcelDetails(null, dimensions())),
                        "parcel.weightKg", DeliveryValidationError.Code.REQUIRED),
                Arguments.of(request("Pickup", "Drop-off", "0"),
                        "parcel.weightKg", DeliveryValidationError.Code.MUST_BE_POSITIVE),
                Arguments.of(request("Pickup", "Drop-off", "-0.001"),
                        "parcel.weightKg", DeliveryValidationError.Code.MUST_BE_POSITIVE),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off", new ParcelDetails(BigDecimal.ONE, null)),
                        "parcel.dimensionsCm", DeliveryValidationError.Code.REQUIRED));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void returnsClearFieldErrorsBeforeCallingDependencies(DeliveryQuoteRequest request, String field,
                                                         DeliveryValidationError.Code code) {
        DeliveryQuoteService service = noDependencyCallsAllowed();

        DeliveryQuoteResult.Invalid result = assertInstanceOf(DeliveryQuoteResult.Invalid.class,
                service.quote(request));

        assertEquals(1, result.errors().size());
        assertEquals(field, result.errors().getFirst().field());
        assertEquals(code, result.errors().getFirst().code());
        assertFalse(result.errors().getFirst().message().isBlank());
    }

    static Stream<Arguments> invalidDimensions() {
        return Stream.of("length", "width", "height").flatMap(field ->
                Stream.of((BigDecimal) null, BigDecimal.ZERO, new BigDecimal("-0.1"))
                        .map(value -> Arguments.of(field, value)));
    }

    @ParameterizedTest
    @MethodSource("invalidDimensions")
    void validatesEveryDimension(String field, BigDecimal value) {
        DimensionsCm size = new DimensionsCm(field.equals("length") ? value : BigDecimal.ONE,
                field.equals("width") ? value : BigDecimal.ONE,
                field.equals("height") ? value : BigDecimal.ONE);
        DeliveryQuoteRequest request = new DeliveryQuoteRequest("Pickup", "Drop-off",
                new ParcelDetails(BigDecimal.ONE, size));

        DeliveryQuoteResult.Invalid result = assertInstanceOf(DeliveryQuoteResult.Invalid.class,
                noDependencyCallsAllowed().quote(request));

        assertEquals(1, result.errors().size());
        assertEquals("parcel.dimensionsCm." + field, result.errors().getFirst().field());
        assertEquals(value == null ? DeliveryValidationError.Code.REQUIRED
                : DeliveryValidationError.Code.MUST_BE_POSITIVE, result.errors().getFirst().code());
    }

    @Test
    void aggregatesIndependentErrorsAndReturnsAnImmutableList() {
        DeliveryQuoteRequest request = new DeliveryQuoteRequest("", null,
                new ParcelDetails(BigDecimal.ZERO, new DimensionsCm(null, BigDecimal.ZERO, new BigDecimal("-1"))));

        DeliveryQuoteResult.Invalid result = assertInstanceOf(DeliveryQuoteResult.Invalid.class,
                noDependencyCallsAllowed().quote(request));

        assertEquals(List.of("pickupAddress", "dropoffAddress", "parcel.weightKg",
                "parcel.dimensionsCm.length", "parcel.dimensionsCm.width", "parcel.dimensionsCm.height"),
                result.errors().stream().map(DeliveryValidationError::field).toList());
        assertThrows(UnsupportedOperationException.class, () -> result.errors().clear());
    }

    private static DeliveryQuoteService noDependencyCallsAllowed() {
        return new DeliveryQuoteService((pickup, dropOff) -> {
            fail("Invalid input must not reach resolver");
            return new ZoneResolution.Unavailable();
        }, input -> {
            fail("Invalid input must not reach pricing");
            return new QuoteResult.PricingUnavailable();
        });
    }

    @Test
    void defaultServiceReturnsExplicitlyUnavailableRatherThanAnEstimate() {
        DeliveryQuoteResult.Unavailable result = assertInstanceOf(DeliveryQuoteResult.Unavailable.class,
                new DeliveryQuoteService().quote(validRequest()));

        assertEquals(DeliveryQuoteResult.UnavailableReason.ZONE_CONFIGURATION, result.reason());
    }

    @Test
    void missingZoneConfigurationDoesNotReachPricing() {
        DeliveryQuoteService service = new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Unavailable(),
                input -> { throw new AssertionError("Pricing must not run without zone configuration"); });

        DeliveryQuoteResult.Unavailable result = assertInstanceOf(DeliveryQuoteResult.Unavailable.class,
                service.quote(validRequest()));

        assertEquals(DeliveryQuoteResult.UnavailableReason.ZONE_CONFIGURATION, result.reason());
    }

    @Test
    void missingPricingConfigurationIsDifferentFromMissingMappings() {
        DeliveryQuoteService service = new DeliveryQuoteService(fixtureResolver(), new ZoneWeightPricingStrategy());

        DeliveryQuoteResult.Unavailable result = assertInstanceOf(DeliveryQuoteResult.Unavailable.class,
                service.quote(validRequest()));

        assertEquals(DeliveryQuoteResult.UnavailableReason.PRICING_CONFIGURATION, result.reason());
    }

    @ParameterizedTest
    @EnumSource(ZoneResolution.Location.class)
    void unsupportedLocationsDoNotReachPricing(ZoneResolution.Location location) {
        DeliveryQuoteService service = new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Unsupported(location),
                input -> { throw new AssertionError("Pricing must not run for unsupported locations"); });

        DeliveryQuoteResult.Unsupported result = assertInstanceOf(DeliveryQuoteResult.Unsupported.class,
                service.quote(validRequest()));

        assertEquals(location == ZoneResolution.Location.PICKUP
                ? DeliveryQuoteResult.UnsupportedReason.PICKUP_LOCATION
                : DeliveryQuoteResult.UnsupportedReason.DROP_OFF_LOCATION, result.reason());
    }

    @ParameterizedTest
    @CsvSource({"Other pickup,Test drop-off,PICKUP_LOCATION", "Test pickup,Other drop-off,DROP_OFF_LOCATION"})
    void fixtureResolverDistinguishesUnsupportedAddresses(String pickup, String dropOff,
                                                         DeliveryQuoteResult.UnsupportedReason reason) {
        DeliveryQuoteService service = new DeliveryQuoteService(fixtureResolver(),
                new ZoneWeightPricingStrategy(() -> Optional.of(fixtureRules())));

        DeliveryQuoteResult.Unsupported result = assertInstanceOf(DeliveryQuoteResult.Unsupported.class,
                service.quote(request(pickup, dropOff, "1")));

        assertEquals(reason, result.reason());
    }

    @ParameterizedTest
    @CsvSource({"A,C,1,ZONE_PAIR", "A,B,10,WEIGHT"})
    void preservesUnsupportedPricingOutcomes(String pickupZone, String dropOffZone, String weight,
                                             DeliveryQuoteResult.UnsupportedReason reason) {
        DeliveryQuoteService service = new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Resolved(pickupZone, dropOffZone),
                new ZoneWeightPricingStrategy(() -> Optional.of(fixtureRules())));

        DeliveryQuoteResult.Unsupported result = assertInstanceOf(DeliveryQuoteResult.Unsupported.class,
                service.quote(request("Test pickup", "Test drop-off", weight)));

        assertEquals(reason, result.reason());
    }

    @Test
    void emptyPresentPricingTableHasNoSupportedRoutes() {
        PricingRules empty = new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP, List.of());
        DeliveryQuoteService service = new DeliveryQuoteService(fixtureResolver(),
                new ZoneWeightPricingStrategy(() -> Optional.of(empty)));

        DeliveryQuoteResult.Unsupported result = assertInstanceOf(DeliveryQuoteResult.Unsupported.class,
                service.quote(validRequest()));

        assertEquals(DeliveryQuoteResult.UnsupportedReason.ZONE_PAIR, result.reason());
    }

    @Test
    void dimensionChangesDoNotInventVolumetricWeightOrSurcharges() {
        DeliveryQuoteService service = new DeliveryQuoteService(fixtureResolver(),
                new ZoneWeightPricingStrategy(() -> Optional.of(fixtureRules())));
        DeliveryQuoteRequest differentSize = new DeliveryQuoteRequest("Test pickup", "Test drop-off",
                new ParcelDetails(new BigDecimal("0.75"), new DimensionsCm(new BigDecimal("0.0001"),
                        new BigDecimal("99999999999"), BigDecimal.ONE)));

        assertEquals(service.quote(validRequest()), service.quote(differentSize));
    }

    @Test
    void providerFailureIsNotMisreportedAsUnsupportedCoverage() {
        IllegalStateException failure = new IllegalStateException("Test configuration failure");
        DeliveryQuoteService service = new DeliveryQuoteService((pickup, dropOff) -> { throw failure; },
                new ZoneWeightPricingStrategy());

        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.quote(validRequest())));
    }
}
