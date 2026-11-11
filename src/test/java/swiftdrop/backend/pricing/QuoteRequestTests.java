package swiftdrop.backend.pricing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuoteRequestTests {

    @ParameterizedTest
    @ValueSource(strings = {"0.000001", "1.25", "1000000000000000000000000000000"})
    void acceptsPositiveWeightWithoutInventingLimitsOrChangingPrecision(String weight) {
        BigDecimal parcelWeight = new BigDecimal(weight);

        QuoteRequest request = new QuoteRequest("Test pickup", "Test drop-off", parcelWeight);

        assertEquals("Test pickup", request.pickupLocation());
        assertEquals("Test drop-off", request.dropOffLocation());
        assertEquals(parcelWeight, request.parcelWeight());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void rejectsMissingPickup(String pickup) {
        assertThrows(IllegalArgumentException.class,
                () -> new QuoteRequest(pickup, "Test drop-off", BigDecimal.ONE));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void rejectsMissingDropOff(String dropOff) {
        assertThrows(IllegalArgumentException.class,
                () -> new QuoteRequest("Test pickup", dropOff, BigDecimal.ONE));
    }

    @Test
    void rejectsMissingWeight() {
        assertThrows(IllegalArgumentException.class,
                () -> new QuoteRequest("Test pickup", "Test drop-off", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-0.001", "-10"})
    void rejectsNonpositiveWeight(String weight) {
        assertThrows(IllegalArgumentException.class,
                () -> new QuoteRequest("Test pickup", "Test drop-off", new BigDecimal(weight)));
    }
}
