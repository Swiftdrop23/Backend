package swiftdrop.backend.pricing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnavailablePricingServiceTests {

    private final PricingService pricingService = new UnavailablePricingService();

    @Test
    void validInputsReturnExplicitUnavailableOutcomeWithoutAnAmount() {
        QuoteRequest request = new QuoteRequest("Unmapped pickup", "Unmapped drop-off", new BigDecimal("2.50"));

        QuoteResult result = pricingService.quote(request);

        assertInstanceOf(QuoteResult.PricingUnavailable.class, result);
        assertTrue(result.amount().isEmpty());
    }

    @Test
    void rejectsMissingRequestInsteadOfReturningPricingUnavailable() {
        assertThrows(IllegalArgumentException.class, () -> pricingService.quote(null));
    }
}
