package swiftdrop.backend.pricing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ZoneWeightPricingStrategyTests {

    // All routes, bands, currency, and amounts in this class are test fixtures only.
    private static ZoneWeightRule rule(String pickup, String dropOff, String min, String max,
                                       String base, String rate) {
        return new ZoneWeightRule(pickup, dropOff, new BigDecimal(min), new BigDecimal(max),
                new BigDecimal(base), new BigDecimal(rate));
    }

    private static PricingRules rules(ZoneWeightRule... rules) {
        return new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP, List.of(rules));
    }

    private static ZoneQuoteRequest request(String pickup, String dropOff, String weight) {
        return new ZoneQuoteRequest(pickup, dropOff, new BigDecimal(weight));
    }

    private static ZoneWeightPricingStrategy strategy(PricingRules rules) {
        return new ZoneWeightPricingStrategy(() -> Optional.of(rules));
    }

    @ParameterizedTest
    @CsvSource({"A,B,4.00", "A,C,7.00", "B,A,10.00"})
    void selectsExplicitDirectionalZonePair(String pickup, String dropOff, String expected) {
        PricingStrategy strategy = strategy(rules(
                rule("A", "B", "0", "10", "1", "1.5"),
                rule("A", "C", "0", "10", "2", "2.5"),
                rule("B", "A", "0", "10", "3", "3.5")));

        QuoteResult.Priced result = assertInstanceOf(QuoteResult.Priced.class,
                strategy.quote(request(pickup, dropOff, "2")));

        assertEquals(new BigDecimal(expected), result.amount().orElseThrow());
        assertEquals(Currency.getInstance("USD"), result.currency());
    }

    @ParameterizedTest
    @CsvSource({"0.0001,1.00", "4.999,6.00", "5,20.00", "5.00,20.00", "9.999,30.00"})
    void appliesLowerInclusiveUpperExclusiveBandsRegardlessOfRuleOrder(String weight, String expected) {
        PricingStrategy strategy = strategy(rules(
                rule("A", "B", "5", "10", "10", "2"),
                rule("A", "B", "0", "5", "1", "1")));

        QuoteResult result = strategy.quote(request("A", "B", weight));

        assertEquals(new BigDecimal(expected), result.amount().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.5", "3", "4", "10", "1000000000000000000000"})
    void returnsUnsupportedForWeightsBelowBandsInGapsOrAtOrAboveFinalUpperBound(String weight) {
        PricingStrategy strategy = strategy(rules(
                rule("A", "B", "1", "3", "1", "1"),
                rule("A", "B", "5", "10", "2", "2")));

        QuoteResult.Unsupported result = assertInstanceOf(QuoteResult.Unsupported.class,
                strategy.quote(request("A", "B", weight)));

        assertEquals(QuoteResult.UnsupportedReason.WEIGHT, result.reason());
        assertTrue(result.amount().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"A,C", "B,A", "a,B"})
    void doesNotInferMappingsCaseNormalizationOrReverseRoutes(String pickup, String dropOff) {
        QuoteResult.Unsupported result = assertInstanceOf(QuoteResult.Unsupported.class,
                strategy(rules(rule("A", "B", "0", "10", "1", "1")))
                        .quote(request(pickup, dropOff, "1")));

        assertEquals(QuoteResult.UnsupportedReason.ZONE_PAIR, result.reason());
        assertTrue(result.amount().isEmpty());
    }

    @Test
    void missingProviderAndMissingSnapshotBothReturnUnavailable() {
        ZoneQuoteRequest request = request("A", "B", "1");
        for (PricingStrategy strategy : List.of(new ZoneWeightPricingStrategy(),
                new ZoneWeightPricingStrategy(Optional::empty))) {
            QuoteResult result = strategy.quote(request);
            assertInstanceOf(QuoteResult.PricingUnavailable.class, result);
            assertTrue(result.amount().isEmpty());
        }
    }

    @Test
    void emptyConfiguredTableReturnsUnsupportedRatherThanAFreeQuote() {
        QuoteResult.Unsupported result = assertInstanceOf(QuoteResult.Unsupported.class,
                strategy(rules()).quote(request("A", "B", "1")));

        assertEquals(QuoteResult.UnsupportedReason.ZONE_PAIR, result.reason());
        assertTrue(result.amount().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"0.1,0.2,0.3,0.16", "0.004,0.004,2,0.01",
            "9007199254740993.00,0.10,0.3,9007199254740993.03", "0,0,1,0.00"})
    void computesExactlyAndRoundsOnlyTheFinalAmount(String base, String rate, String weight, String expected) {
        QuoteResult result = strategy(rules(rule("A", "B", "0", "10", base, rate)))
                .quote(request("A", "B", weight));

        assertEquals(new BigDecimal(expected), result.amount().orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({"HALF_UP,1.01", "HALF_EVEN,1.00", "DOWN,1.00"})
    void usesSuppliedRoundingPolicy(String rounding, String expected) {
        PricingRules rules = new PricingRules(Currency.getInstance("EUR"), 2,
                RoundingMode.valueOf(rounding), List.of(rule("A", "B", "0", "10", "1.005", "0")));

        QuoteResult.Priced result = assertInstanceOf(QuoteResult.Priced.class,
                strategy(rules).quote(request("A", "B", "1")));

        assertEquals(new BigDecimal(expected), result.quotedAmount());
        assertEquals(Currency.getInstance("EUR"), result.currency());
    }

    @Test
    void usesSuppliedScaleRatherThanInferringCurrencyMinorUnits() {
        PricingRules rules = new PricingRules(Currency.getInstance("USD"), 3, RoundingMode.HALF_UP,
                List.of(rule("A", "B", "0", "10", "0", "0.12345")));

        assertEquals(new BigDecimal("0.123"), strategy(rules).quote(request("A", "B", "1"))
                .amount().orElseThrow());
    }

    @Test
    void unnecessaryRoundingPolicyFailsExplicitlyIfRoundingIsRequired() {
        PricingRules rules = new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.UNNECESSARY,
                List.of(rule("A", "B", "0", "10", "1.005", "0")));

        assertThrows(ArithmeticException.class, () -> strategy(rules).quote(request("A", "B", "1")));
    }

    @Test
    void readsOneFreshSnapshotPerQuote() {
        AtomicInteger lookups = new AtomicInteger();
        PricingRules first = rules(rule("A", "B", "0", "10", "1", "0"));
        PricingRules second = rules(rule("A", "B", "0", "10", "2", "0"));
        PricingStrategy strategy = new ZoneWeightPricingStrategy(
                () -> Optional.of(lookups.incrementAndGet() == 1 ? first : second));

        assertEquals(new BigDecimal("1.00"), strategy.quote(request("A", "B", "1")).amount().orElseThrow());
        assertEquals(new BigDecimal("2.00"), strategy.quote(request("A", "B", "1")).amount().orElseThrow());
        assertEquals(2, lookups.get());
    }

    @Test
    void providerFailuresAreNotDisguisedAsMissingRules() {
        IllegalStateException failure = new IllegalStateException("Test provider failure");
        PricingStrategy strategy = new ZoneWeightPricingStrategy(() -> { throw failure; });

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> strategy.quote(request("A", "B", "1"))));
        assertThrows(NullPointerException.class,
                () -> new ZoneWeightPricingStrategy(() -> null).quote(request("A", "B", "1")));
    }

    @Test
    void rejectsNullRequestBeforeCallingProvider() {
        PricingStrategy strategy = new ZoneWeightPricingStrategy(() -> {
            fail("Provider must not be called for invalid input");
            return Optional.empty();
        });

        assertThrows(IllegalArgumentException.class, () -> strategy.quote(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01"})
    void rejectsNonpositiveZoneRequestWeight(String weight) {
        assertThrows(IllegalArgumentException.class, () -> request("A", "B", weight));
    }

    @Test
    void rejectsMissingZoneRequestInputs() {
        assertThrows(IllegalArgumentException.class, () -> new ZoneQuoteRequest(null, "B", BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneQuoteRequest("A", " \t", BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneQuoteRequest("", "B", BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneQuoteRequest("A", null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneQuoteRequest("A", "B", null));
    }
}
