package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.DimensionsCm;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.ParcelDetails;
import swiftdrop.backend.pricing.PricingRules;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.pricing.ZoneWeightPricingStrategy;
import swiftdrop.backend.pricing.ZoneWeightRule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class QuoteConfirmationServiceTests {

    // All quote references, zones, measurements, amounts and currencies are test fixtures only.
    private static final String QUOTE_ID = "test-issued-quote";
    private static final String CUSTOMER = "test-customer";
    private static final CustomerIdentityProvider.Authenticated AUTH = new CustomerIdentityProvider.Authenticated(CUSTOMER);

    private static IssuedQuoteLookupResult.Found found(DeliveryQuoteRequest details, QuoteResult.Priced price) {
        return new IssuedQuoteLookupResult.Found(new IssuedQuoteSnapshot(QUOTE_ID, CUSTOMER, details, price));
    }

    private static DeliveryQuoteRequest details() {
        return new DeliveryQuoteRequest("Test pickup", "Test drop-off", new ParcelDetails(BigDecimal.ONE,
                new DimensionsCm(new BigDecimal("10"), new BigDecimal("20"), new BigDecimal("30"))));
    }

    private static QuoteResult.Priced price(String amount, String currency) {
        return new QuoteResult.Priced(new BigDecimal(amount), Currency.getInstance(currency));
    }

    private static DeliveryQuoteService currentQuoteService(String amount, String currency) {
        PricingRules rules = new PricingRules(Currency.getInstance(currency), 4, RoundingMode.HALF_UP,
                List.of(new ZoneWeightRule("A", "B", BigDecimal.ZERO, BigDecimal.TEN,
                        new BigDecimal(amount), BigDecimal.ZERO)));
        return new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"),
                new ZoneWeightPricingStrategy(() -> Optional.of(rules)));
    }

    private static IssuedQuoteLookup issued(DeliveryQuoteRequest details, String amount, String currency) {
        return (customer, quoteId) -> {
            assertEquals(AUTH, customer);
            assertEquals(QUOTE_ID, quoteId);
            return found(details, price(amount, currency));
        };
    }

    @ParameterizedTest
    @CsvSource({"2.50,3.00,USD,USD", "2.50,1.00,USD,USD", "2.50,2.50,USD,EUR",
            "2.50,3.00,USD,EUR", "2.5000,2.5001,USD,USD"})
    void changedAmountsOrCurrencyRequireReviewWithCurrentServerQuote(String previous, String current,
                                                                    String previousCurrency, String currentCurrency) {
        QuoteConfirmationService service = new QuoteConfirmationService(issued(details(), previous, previousCurrency),
                currentQuoteService(current, currentCurrency));

        QuoteConfirmationResult.PriceChanged result = assertInstanceOf(QuoteConfirmationResult.PriceChanged.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(new BigDecimal(current).setScale(4), result.revisedQuote().price().quotedAmount());
        assertEquals(Currency.getInstance(currentCurrency), result.revisedQuote().price().currency());
    }

    @ParameterizedTest
    @CsvSource({"2.50,2.50", "2.0,2.00", "2.50000,2.5", "0,0.00",
            "9007199254740993.0000,9007199254740993.00"})
    void unchangedNumericAmountAndCurrencyMayProceedWithServerDetails(String previous, String current) {
        DeliveryQuoteRequest serverDetails = details();
        QuoteConfirmationService service = new QuoteConfirmationService(issued(serverDetails, previous, "USD"),
                currentQuoteService(current, "USD"));

        QuoteConfirmationResult.MayProceed result = assertInstanceOf(QuoteConfirmationResult.MayProceed.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertSame(serverDetails, result.details());
        assertEquals(new BigDecimal(current).setScale(4), result.currentQuote().price().quotedAmount());
        assertEquals(Currency.getInstance("USD"), result.currentQuote().price().currency());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void missingReferenceIsInvalidAndDoesNotCallLookup(String quoteId) {
        QuoteConfirmationService service = new QuoteConfirmationService((customer, reference) -> {
            fail("Invalid reference must not trigger lookup");
            return new IssuedQuoteLookupResult.NotFound();
        }, noCalculationAllowed());

        QuoteConfirmationResult.Invalid result = assertInstanceOf(QuoteConfirmationResult.Invalid.class,
                service.evaluate(AUTH, quoteId));

        assertEquals(List.of(new DeliveryValidationError("quoteId", DeliveryValidationError.Code.REQUIRED,
                "Issued quote reference is required")), result.validation().errors());
    }

    @Test
    void missingOrInaccessibleIssuedQuoteNeverAllowsCreationOrRepricing() {
        QuoteConfirmationService service = new QuoteConfirmationService(
                (customer, reference) -> new IssuedQuoteLookupResult.NotFound(), noCalculationAllowed());

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, service.evaluate(AUTH, QUOTE_ID));
    }

    @Test
    void unavailableLookupIsNotMisreportedAsMissingQuote() {
        QuoteConfirmationService service = new QuoteConfirmationService(
                (customer, reference) -> new IssuedQuoteLookupResult.Unavailable(), noCalculationAllowed());

        QuoteConfirmationResult.Unavailable result = assertInstanceOf(QuoteConfirmationResult.Unavailable.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(QuoteConfirmationResult.UnavailableReason.ISSUED_QUOTE_LOOKUP, result.reason());
    }

    static Stream<Arguments> invalidDetails() {
        ParcelDetails parcel = details().parcel();
        return Stream.of(
                Arguments.of(null, "request"),
                Arguments.of(new DeliveryQuoteRequest("", "Drop-off", parcel), "pickupAddress"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", null, parcel), "dropoffAddress"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off", null), "parcel"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off",
                        new ParcelDetails(BigDecimal.ZERO, parcel.dimensionsCm())), "parcel.weightKg"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off",
                        new ParcelDetails(new BigDecimal("-1"), parcel.dimensionsCm())), "parcel.weightKg"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off",
                        new ParcelDetails(null, parcel.dimensionsCm())), "parcel.weightKg"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off",
                        new ParcelDetails(BigDecimal.ONE, null)), "parcel.dimensionsCm"),
                Arguments.of(new DeliveryQuoteRequest("Pickup", "Drop-off", new ParcelDetails(BigDecimal.ONE,
                        new DimensionsCm(BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE))),
                        "parcel.dimensionsCm.length"));
    }

    @ParameterizedTest
    @MethodSource("invalidDetails")
    void revalidatesServerIssuedDetailsBeforePricing(DeliveryQuoteRequest details, String field) {
        QuoteConfirmationService service = new QuoteConfirmationService(issued(details, "2.50", "USD"),
                noCalculationAllowed());

        QuoteConfirmationResult.Invalid result = assertInstanceOf(QuoteConfirmationResult.Invalid.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(1, result.validation().errors().size());
        assertEquals(field, result.validation().errors().getFirst().field());
        assertFalse(result.validation().errors().getFirst().message().isBlank());
    }

    private static DeliveryQuoteService noCalculationAllowed() {
        return new DeliveryQuoteService((pickup, dropOff) -> {
            throw new AssertionError("No zone resolution expected");
        }, input -> {
            throw new AssertionError("No pricing expected");
        });
    }

    @ParameterizedTest
    @EnumSource(DeliveryQuoteResult.UnavailableReason.class)
    void mapsMissingCurrentConfigurationToUnavailable(DeliveryQuoteResult.UnavailableReason reason) {
        DeliveryQuoteService current = reason == DeliveryQuoteResult.UnavailableReason.ZONE_CONFIGURATION
                ? new DeliveryQuoteService()
                : new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"),
                        new ZoneWeightPricingStrategy());
        QuoteConfirmationService service = new QuoteConfirmationService(issued(details(), "2.50", "USD"), current);

        QuoteConfirmationResult.Unavailable result = assertInstanceOf(QuoteConfirmationResult.Unavailable.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(QuoteConfirmationResult.UnavailableReason.valueOf(reason.name()), result.reason());
    }

    @ParameterizedTest
    @EnumSource(ZoneResolution.Location.class)
    void mapsUnsupportedPickupAndDropOffWithoutCalculating(ZoneResolution.Location location) {
        DeliveryQuoteService current = new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Unsupported(location),
                input -> { throw new AssertionError("Unsupported location must not reach pricing"); });
        QuoteConfirmationService service = new QuoteConfirmationService(issued(details(), "2.50", "USD"), current);

        QuoteConfirmationResult.Unsupported result = assertInstanceOf(QuoteConfirmationResult.Unsupported.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(location == ZoneResolution.Location.PICKUP
                ? DeliveryQuoteResult.UnsupportedReason.PICKUP_LOCATION
                : DeliveryQuoteResult.UnsupportedReason.DROP_OFF_LOCATION, result.reason());
    }

    @ParameterizedTest
    @CsvSource({"A,C,ZONE_PAIR", "A,B,WEIGHT"})
    void unsupportedCurrentRouteOrWeightCannotProceedEvenWithAnIssuedQuote(String pickupZone, String dropOffZone,
                                                                        DeliveryQuoteResult.UnsupportedReason reason) {
        PricingRules rules = new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP,
                List.of(new ZoneWeightRule("A", "B", BigDecimal.ZERO, BigDecimal.ONE,
                        BigDecimal.ONE, BigDecimal.ONE)));
        DeliveryQuoteService current = new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Resolved(pickupZone, dropOffZone),
                new ZoneWeightPricingStrategy(() -> Optional.of(rules)));
        QuoteConfirmationService service = new QuoteConfirmationService(issued(details(), "2.50", "USD"), current);

        QuoteConfirmationResult.Unsupported result = assertInstanceOf(QuoteConfirmationResult.Unsupported.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(reason, result.reason());
    }

    @Test
    void usesServerSnapshotDetailsNotJustItsPreviouslyPresentedAmount() {
        // Server weight is at the fixture band's excluded upper bound, regardless of its old fee.
        DeliveryQuoteRequest serverDetails = new DeliveryQuoteRequest("Test pickup", "Test drop-off",
                new ParcelDetails(BigDecimal.TEN, details().parcel().dimensionsCm()));
        QuoteConfirmationService service = new QuoteConfirmationService(issued(serverDetails, "2.50", "USD"),
                currentQuoteService("2.50", "USD"));

        QuoteConfirmationResult.Unsupported result = assertInstanceOf(QuoteConfirmationResult.Unsupported.class,
                service.evaluate(AUTH, QUOTE_ID));

        assertEquals(DeliveryQuoteResult.UnsupportedReason.WEIGHT, result.reason());
    }

    @Test
    void repeatedEvaluationRecalculatesAndDoesNotConsumeOrAcceptAChangedPrice() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger calculations = new AtomicInteger();
        IssuedQuoteLookup lookup = (customer, reference) -> {
            lookups.incrementAndGet();
            return found(details(), price("2.50", "USD"));
        };
        DeliveryQuoteService current = new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"),
                input -> {
                    calculations.incrementAndGet();
                    return price("3.00", "USD");
                });
        QuoteConfirmationService service = new QuoteConfirmationService(lookup, current);

        assertInstanceOf(QuoteConfirmationResult.PriceChanged.class, service.evaluate(AUTH, QUOTE_ID));
        assertInstanceOf(QuoteConfirmationResult.PriceChanged.class, service.evaluate(AUTH, QUOTE_ID));
        assertEquals(2, lookups.get());
        assertEquals(2, calculations.get());
    }

    @Test
    void unexpectedLookupFailureIsNotConvertedIntoPricingApprovalOrNotFound() {
        IllegalStateException failure = new IllegalStateException("Test lookup failure");
        QuoteConfirmationService service = new QuoteConfirmationService((customer, reference) -> { throw failure; },
                noCalculationAllowed());

        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.evaluate(AUTH, QUOTE_ID)));
    }

    @ParameterizedTest
    @CsvSource({"another-customer,test-issued-quote", "test-customer,another-quote"})
    void verifiesReturnedOwnerAndReferenceBeforeRevalidation(String owner, String reference) {
        QuoteConfirmationService service = new QuoteConfirmationService((customer, requested) -> {
            assertEquals(AUTH, customer);
            assertEquals(QUOTE_ID, requested);
            return new IssuedQuoteLookupResult.Found(new IssuedQuoteSnapshot(reference, owner,
                    details(), price("2.50", "USD")));
        }, noCalculationAllowed());

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, service.evaluate(AUTH, QUOTE_ID));
    }

    @Test
    void cannotEvaluateWithoutAnAuthenticatedContext() {
        QuoteConfirmationService service = new QuoteConfirmationService((customer, reference) -> {
            throw new AssertionError("Missing authenticated context must not reach lookup");
        }, noCalculationAllowed());

        assertThrows(NullPointerException.class, () -> service.evaluate(null, QUOTE_ID));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void snapshotCannotOmitOwnerOrQuoteReference(String missing) {
        assertThrows(IllegalArgumentException.class,
                () -> new IssuedQuoteSnapshot(QUOTE_ID, missing, details(), price("2.50", "USD")));
        assertThrows(IllegalArgumentException.class,
                () -> new IssuedQuoteSnapshot(missing, CUSTOMER, details(), price("2.50", "USD")));
    }
}
