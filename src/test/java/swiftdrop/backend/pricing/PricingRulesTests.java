package swiftdrop.backend.pricing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PricingRulesTests {

    // Synthetic configuration only; not production defaults.
    private static ZoneWeightRule rule(String min, String max) {
        return new ZoneWeightRule("A", "B", new BigDecimal(min), new BigDecimal(max),
                BigDecimal.ONE, BigDecimal.ONE);
    }

    private static PricingRules rules(List<ZoneWeightRule> rules) {
        return new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP, rules);
    }

    @ParameterizedTest
    @CsvSource({"0,5,4,10", "0,10,2,3", "0,5,0.00,5.00", "4,10,0,5"})
    void rejectsPartialNestedDuplicateAndReversedOrderOverlaps(String min1, String max1,
                                                              String min2, String max2) {
        assertThrows(IllegalArgumentException.class,
                () -> rules(List.of(rule(min1, max1), rule(min2, max2))));
    }

    @Test
    void acceptsAdjacentBandsGapsAndIdenticalBandsForDifferentZonePairs() {
        assertDoesNotThrow(() -> rules(List.of(rule("0", "5"), rule("5.00", "10"), rule("12", "20"),
                new ZoneWeightRule("B", "A", BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE))));
    }

    @ParameterizedTest
    @CsvSource({"-1,5", "5,5.00", "6,5"})
    void rejectsInvalidWeightRanges(String min, String max) {
        assertThrows(IllegalArgumentException.class, () -> rule(min, max));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsMissingRuleZoneIdentifiers(String zone) {
        assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule(zone, "B",
                BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule("A", zone,
                BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE));
    }

    @Test
    void rejectsMissingBoundsAndNegativeOrMissingAmounts() {
        assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule("A", "B",
                null, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule("A", "B",
                BigDecimal.ZERO, null, BigDecimal.ONE, BigDecimal.ONE));
        for (BigDecimal invalidAmount : Arrays.asList(null, new BigDecimal("-0.01"))) {
            assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule("A", "B",
                    BigDecimal.ZERO, BigDecimal.TEN, invalidAmount, BigDecimal.ONE));
            assertThrows(IllegalArgumentException.class, () -> new ZoneWeightRule("A", "B",
                    BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ONE, invalidAmount));
        }
    }

    @Test
    void rejectsMissingMonetaryPolicyAndInvalidRuleLists() {
        assertThrows(IllegalArgumentException.class,
                () -> new PricingRules(null, 2, RoundingMode.HALF_UP, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new PricingRules(Currency.getInstance("USD"), -1, RoundingMode.HALF_UP, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new PricingRules(Currency.getInstance("USD"), 2, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> rules(null));
        assertThrows(IllegalArgumentException.class, () -> rules(Arrays.asList(rule("0", "5"), null)));
    }

    @Test
    void snapshotCannotBeChangedThroughItsSourceOrAccessor() {
        List<ZoneWeightRule> supplied = new ArrayList<>(List.of(rule("0", "5")));
        PricingRules snapshot = rules(supplied);

        supplied.add(rule("1", "3"));

        assertEquals(1, snapshot.rules().size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.rules().add(rule("5", "10")));
    }
}
