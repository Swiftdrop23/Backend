package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.DimensionsCm;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest.ParcelDetails;
import swiftdrop.backend.parcel.ConfirmedParcelCreation;
import swiftdrop.backend.pricing.PricingRules;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.pricing.ZoneWeightPricingStrategy;
import swiftdrop.backend.pricing.ZoneWeightRule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ConfirmedDeliveryServiceTests {

    // Every identity, quote, route, price, and receipt below is test-only data.
    private static final String CUSTOMER = "test-customer";
    private static final String QUOTE = "test-issued-quote";

    private static DeliveryQuoteRequest details() {
        return new DeliveryQuoteRequest("Test pickup", "Test drop-off", new ParcelDetails(BigDecimal.ONE,
                new DimensionsCm(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)));
    }

    private static QuoteResult.Priced price(String amount) {
        return new QuoteResult.Priced(new BigDecimal(amount), Currency.getInstance("USD"));
    }

    private static IssuedQuoteLookupResult.Found issued() {
        return new IssuedQuoteLookupResult.Found(new IssuedQuoteSnapshot(QUOTE, CUSTOMER, details(), price("2.50")));
    }

    private static DeliveryQuoteService quotes() {
        PricingRules rules = new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP,
                List.of(new ZoneWeightRule("A", "B", BigDecimal.ZERO, BigDecimal.TEN,
                        BigDecimal.ONE, new BigDecimal("1.50"))));
        return new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"),
                new ZoneWeightPricingStrategy(() -> Optional.of(rules)));
    }

    private static QuoteConfirmationService confirmation() {
        return new QuoteConfirmationService((customer, reference) -> {
            throw new AssertionError("Creation must use the atomic store snapshot, not perform a second lookup");
        }, quotes());
    }

    private static CustomerIdentityProvider identity() {
        return () -> new CustomerIdentityProvider.Authenticated(CUSTOMER);
    }

    private static DeliveryCreationDetails creationDetails() {
        return new DeliveryCreationDetails("Test recipient", "Test phone");
    }

    private static ConfirmedParcelCreation.Created receipt() {
        // Fixed fixture receipt only: no second tracking-number generator.
        return new ConfirmedParcelCreation.Created(new ConfirmedParcelCreation.Receipt(42L, "fixture-tracking"));
    }

    @Test
    void successfulFixtureCreationPreservesOwnerCreatedStateServerDetailsAndAcceptedFee() {
        AtomicReference<ConfirmedParcelCreation.Command> command = new AtomicReference<>();
        SerialStoreDouble store = new SerialStoreDouble();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store,
                accepted -> {
                    command.set(accepted);
                    return receipt();
                });

        DeliveryCreationResult.Created result = assertInstanceOf(DeliveryCreationResult.Created.class,
                service.create(QUOTE, creationDetails()));

        assertSame(command.get(), result.accepted());
        assertEquals(CUSTOMER, result.accepted().customerId());
        assertEquals(QUOTE, result.accepted().quoteId());
        assertEquals(ConfirmedParcelCreation.InitialState.CREATED, result.accepted().initialState());
        assertEquals(details(), result.accepted().details());
        assertEquals(price("2.50"), result.accepted().acceptedFee());
        assertEquals(creationDetails(), result.accepted().creationDetails());
        assertEquals(42L, result.parcel().parcelId());
        assertEquals("fixture-tracking", result.parcel().trackingNumber());
        assertSame(result, store.completed.get(QUOTE));
    }

    private record ConfirmationCase(IssuedQuoteLookupResult snapshot, DeliveryQuoteService quotes) {}

    static Stream<Arguments> rejectedConfirmations() {
        return Stream.of(
                Arguments.of("invalid stored details", new ConfirmationCase(new IssuedQuoteLookupResult.Found(
                        new IssuedQuoteSnapshot(QUOTE, CUSTOMER, null, price("2.50"))), quotes()),
                        QuoteConfirmationResult.Invalid.class),
                Arguments.of("missing quote", new ConfirmationCase(new IssuedQuoteLookupResult.NotFound(), quotes()),
                        QuoteConfirmationResult.QuoteNotFound.class),
                Arguments.of("unavailable quote", new ConfirmationCase(new IssuedQuoteLookupResult.Unavailable(), quotes()),
                        QuoteConfirmationResult.Unavailable.class),
                Arguments.of("missing zones", new ConfirmationCase(issued(), new DeliveryQuoteService()),
                        QuoteConfirmationResult.Unavailable.class),
                Arguments.of("missing pricing", new ConfirmationCase(issued(), new DeliveryQuoteService(
                        (pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"), new ZoneWeightPricingStrategy())),
                        QuoteConfirmationResult.Unavailable.class),
                Arguments.of("unsupported pickup", unsupportedLocation(ZoneResolution.Location.PICKUP),
                        QuoteConfirmationResult.Unsupported.class),
                Arguments.of("unsupported drop-off", unsupportedLocation(ZoneResolution.Location.DROP_OFF),
                        QuoteConfirmationResult.Unsupported.class),
                Arguments.of("unsupported route", new ConfirmationCase(issued(), new DeliveryQuoteService(
                        (pickup, dropOff) -> new ZoneResolution.Resolved("Other zone", "B"),
                        new ZoneWeightPricingStrategy(() -> Optional.of(new PricingRules(Currency.getInstance("USD"),
                                2, RoundingMode.HALF_UP, List.of()))))), QuoteConfirmationResult.Unsupported.class),
                Arguments.of("unsupported weight", new ConfirmationCase(issued(), new DeliveryQuoteService(
                        (pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"),
                        input -> new QuoteResult.Unsupported(QuoteResult.UnsupportedReason.WEIGHT))),
                        QuoteConfirmationResult.Unsupported.class),
                Arguments.of("increased fee", pricedConfirmation(price("3.00")), QuoteConfirmationResult.PriceChanged.class),
                Arguments.of("decreased fee", pricedConfirmation(price("1.00")), QuoteConfirmationResult.PriceChanged.class),
                Arguments.of("changed currency", pricedConfirmation(new QuoteResult.Priced(new BigDecimal("2.50"),
                        Currency.getInstance("EUR"))), QuoteConfirmationResult.PriceChanged.class));
    }

    private static ConfirmationCase unsupportedLocation(ZoneResolution.Location location) {
        return new ConfirmationCase(issued(), new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Unsupported(location),
                input -> { throw new AssertionError("Unsupported locations must not be priced"); }));
    }

    private static ConfirmationCase pricedConfirmation(QuoteResult.Priced current) {
        return new ConfirmationCase(issued(), new DeliveryQuoteService(
                (pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"), input -> current));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedConfirmations")
    void nonProceedDecisionNeverCreatesOrConsumesAQuote(String scenario, ConfirmationCase scenarioData,
                                                       Class<? extends QuoteConfirmationResult> expectedDecision) {
        SerialStoreDouble store = new SerialStoreDouble(scenarioData.snapshot());
        QuoteConfirmationService confirmation = new QuoteConfirmationService((customer, reference) -> {
            throw new AssertionError("Must use the atomic snapshot");
        }, scenarioData.quotes());
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation, store,
                command -> { throw new AssertionError("Must not create for " + scenario); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(QUOTE, creationDetails()));

        assertInstanceOf(expectedDecision, result.decision());
        assertTrue(store.completed.isEmpty());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void invalidReferenceNeverChecksOwnershipOrUsesPersistence(String quoteId) {
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), (customer, quote, decision) -> {
            throw new AssertionError("Invalid reference must not enter persistence");
        }, command -> { throw new AssertionError("Invalid reference must not create a parcel"); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(quoteId, creationDetails()));

        QuoteConfirmationResult.Invalid invalid = assertInstanceOf(QuoteConfirmationResult.Invalid.class, result.decision());
        assertEquals("quoteId", invalid.validation().errors().getFirst().field());
    }

    @Test
    void unauthenticatedAndUnavailableIdentityNeverReachOwnershipStoreOrCreation() {
        for (CustomerIdentityProvider.Identity identity : List.of(new CustomerIdentityProvider.Unauthenticated(),
                new CustomerIdentityProvider.Unavailable())) {
            ConfirmedDeliveryService service = new ConfirmedDeliveryService(() -> identity, confirmation(), (customer, quote, decision) -> {
                throw new AssertionError("No authenticated customer");
            }, command -> { throw new AssertionError("No authenticated customer"); });

            DeliveryCreationResult result = service.create(QUOTE, creationDetails());

            if (identity instanceof CustomerIdentityProvider.Unauthenticated) {
                assertInstanceOf(DeliveryCreationResult.Unauthenticated.class, result);
            } else {
                assertEquals(DeliveryCreationResult.UnavailableReason.IDENTITY,
                        assertInstanceOf(DeliveryCreationResult.Unavailable.class, result).reason());
            }
        }
    }

    @Test
    void foreignQuoteIsNotFoundAndDoesNotReachTheConfirmationLookup() {
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(
                () -> new CustomerIdentityProvider.Authenticated("another-customer"), confirmation(),
                new SerialStoreDouble(),
                command -> { throw new AssertionError("Foreign quote must not create a parcel"); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(QUOTE, creationDetails()));

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, result.decision());
    }

    @Test
    void unavailableOwnershipAndStorageDoNotCreate() {
        for (boolean quoteUnavailable : List.of(true, false)) {
            ConfirmedDeliveryStore store = (customer, quote, decision) -> quoteUnavailable
                    ? decision.apply(new ConfirmedDeliveryStore.State(new IssuedQuoteLookupResult.Unavailable(), Optional.empty()))
                    : new DeliveryCreationResult.Unavailable(DeliveryCreationResult.UnavailableReason.CONFIRMATION_PERSISTENCE);
            ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store,
                    command -> { throw new AssertionError("Unavailable boundary must not create"); });

            DeliveryCreationResult result = service.create(QUOTE, creationDetails());

            if (quoteUnavailable) {
                QuoteConfirmationResult.Unavailable unavailable = assertInstanceOf(QuoteConfirmationResult.Unavailable.class,
                        assertInstanceOf(DeliveryCreationResult.Rejected.class, result).decision());
                assertEquals(QuoteConfirmationResult.UnavailableReason.ISSUED_QUOTE_LOOKUP, unavailable.reason());
            } else {
                assertEquals(DeliveryCreationResult.UnavailableReason.CONFIRMATION_PERSISTENCE,
                        assertInstanceOf(DeliveryCreationResult.Unavailable.class, result).reason());
            }
        }
    }

    @Test
    void duplicateConfirmationReplaysOriginalWithoutRepricingOrRecreating() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger creations = new AtomicInteger();
        QuoteConfirmationService confirmation = new QuoteConfirmationService((customer, reference) -> {
            throw new AssertionError("Must use the atomic store snapshot");
        }, new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"), input -> {
            if (lookups.incrementAndGet() > 1) {
                throw new AssertionError("Successful retry must replay before repricing");
            }
            return price("2.50");
        }));
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation,
                new SerialStoreDouble(), command -> {
                    creations.incrementAndGet();
                    return receipt();
                });

        DeliveryCreationResult first = service.create(QUOTE, creationDetails());
        DeliveryCreationResult second = service.create(QUOTE, creationDetails());

        assertInstanceOf(DeliveryCreationResult.Created.class, first);
        assertSame(first, second);
        assertEquals(1, creations.get());
        assertEquals(1, lookups.get());
    }

    @Test
    void anotherIdentityCannotReadAnExistingCustomersCreationReceipt() {
        AtomicReference<String> customer = new AtomicReference<>(CUSTOMER);
        AtomicInteger creations = new AtomicInteger();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(
                () -> new CustomerIdentityProvider.Authenticated(customer.get()), confirmation(),
                new SerialStoreDouble(), command -> { creations.incrementAndGet(); return receipt(); });

        assertInstanceOf(DeliveryCreationResult.Created.class, service.create(QUOTE, creationDetails()));
        customer.set("another-customer");
        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class, service.create(QUOTE, creationDetails()));

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, result.decision());
        assertEquals(1, creations.get());
    }

    @Test
    void simultaneousConfirmationsCreateOnceUnderTheTestStoresSerializationContract() throws Exception {
        AtomicInteger creations = new AtomicInteger();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(),
                new SerialStoreDouble(), command -> { creations.incrementAndGet(); return receipt(); });
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { start.await(); return service.create(QUOTE, creationDetails()); });
            var second = executor.submit(() -> { start.await(); return service.create(QUOTE, creationDetails()); });
            start.countDown();

            DeliveryCreationResult firstResult = first.get(10, TimeUnit.SECONDS);
            DeliveryCreationResult secondResult = second.get(10, TimeUnit.SECONDS);

            assertInstanceOf(DeliveryCreationResult.Created.class, firstResult);
            assertSame(firstResult, secondResult);
            assertEquals(1, creations.get());
        }
    }

    @Test
    void rejectedOrUnavailableAttemptsDoNotConsumeQuoteAndCanBeRetried() {
        AtomicReference<QuoteResult.Priced> current = new AtomicReference<>(price("3.00"));
        AtomicInteger creations = new AtomicInteger();
        QuoteConfirmationService confirmation = new QuoteConfirmationService((customer, reference) -> issued(),
                new DeliveryQuoteService((pickup, dropOff) -> new ZoneResolution.Resolved("A", "B"), input -> current.get()));
        SerialStoreDouble store = new SerialStoreDouble();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation, store, command -> {
            return creations.incrementAndGet() == 1 ? new ConfirmedParcelCreation.Unavailable() : receipt();
        });

        assertInstanceOf(DeliveryCreationResult.Rejected.class, service.create(QUOTE, creationDetails()));
        assertTrue(store.completed.isEmpty());
        current.set(price("2.50"));
        assertEquals(DeliveryCreationResult.UnavailableReason.PARCEL_CREATION,
                assertInstanceOf(DeliveryCreationResult.Unavailable.class, service.create(QUOTE, creationDetails())).reason());
        assertTrue(store.completed.isEmpty());
        assertInstanceOf(DeliveryCreationResult.Created.class, service.create(QUOTE, creationDetails()));
        assertEquals(2, creations.get());
        assertEquals(1, store.completed.size());
    }

    @Test
    void unsupportedModelNeverRecordsACompletedConfirmation() {
        SerialStoreDouble store = new SerialStoreDouble();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store,
                command -> new ConfirmedParcelCreation.UnsupportedModel(Set.of(ConfirmedParcelCreation.ModelGap.CREATED_STATE)));

        DeliveryCreationResult.ModelUnsupported result = assertInstanceOf(DeliveryCreationResult.ModelUnsupported.class,
                service.create(QUOTE, creationDetails()));

        assertEquals(Set.of(ConfirmedParcelCreation.ModelGap.CREATED_STATE), result.model().gaps());
        assertTrue(store.completed.isEmpty());
    }

    @ParameterizedTest
    @MethodSource("changedCreationDetails")
    void changedDetailsConflictWithoutRecreatingOrOverwritingTheOriginal(DeliveryCreationDetails changed) {
        SerialStoreDouble store = new SerialStoreDouble();
        AtomicInteger creations = new AtomicInteger();
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store,
                command -> { creations.incrementAndGet(); return receipt(); });
        DeliveryCreationResult first = service.create(QUOTE, creationDetails());

        assertInstanceOf(DeliveryCreationResult.Conflict.class, service.create(QUOTE, changed));
        assertSame(first, service.create(QUOTE, creationDetails()));
        assertSame(first, store.completed.get(QUOTE));
        assertEquals(1, creations.get());
    }

    static Stream<DeliveryCreationDetails> changedCreationDetails() {
        return Stream.of(new DeliveryCreationDetails("Different recipient", "Test phone"),
                new DeliveryCreationDetails("Test recipient", "Different phone"),
                new DeliveryCreationDetails("Different recipient", "Different phone"));
    }

    @Test
    void equivalentOuterWhitespaceReplaysTheCanonicalRequest() {
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(),
                new SerialStoreDouble(), command -> receipt());
        DeliveryCreationResult first = service.create(QUOTE,
                new DeliveryCreationDetails("  Test recipient \t", " Test phone "));

        assertSame(first, service.create(QUOTE, creationDetails()));
        assertEquals(creationDetails(), assertInstanceOf(DeliveryCreationResult.Created.class, first)
                .accepted().creationDetails());
    }

    @Test
    void passesTrustedIdentityToTheAtomicOwnerScopedPersistenceBoundary() {
        AtomicReference<CustomerIdentityProvider.Authenticated> observed = new AtomicReference<>();
        ConfirmedDeliveryStore store = (customer, quote, decision) -> {
            observed.set(customer);
            assertEquals(QUOTE, quote);
            return decision.apply(new ConfirmedDeliveryStore.State(issued(), Optional.empty()));
        };
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store, command -> receipt());

        assertInstanceOf(DeliveryCreationResult.Created.class, service.create(QUOTE, creationDetails()));
        assertEquals(new CustomerIdentityProvider.Authenticated(CUSTOMER), observed.get());
    }

    @ParameterizedTest
    @MethodSource("invalidCreationDetails")
    void invalidRecipientDetailsDoNotEnterTheAtomicOperation(DeliveryCreationDetails details, String errorField) {
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(),
                (customer, quote, decision) -> { throw new AssertionError("Invalid details must not reach storage"); },
                command -> { throw new AssertionError("Invalid details must not create a parcel"); });

        DeliveryCreationResult.Rejected rejected = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(QUOTE, details));
        QuoteConfirmationResult.Invalid invalid = assertInstanceOf(QuoteConfirmationResult.Invalid.class, rejected.decision());

        assertEquals(errorField, invalid.validation().errors().getFirst().field());
    }

    static Stream<Arguments> invalidCreationDetails() {
        return Stream.of(Arguments.of(null, "recipient"),
                Arguments.of(new DeliveryCreationDetails(null, "Test phone"), "recipient.name"),
                Arguments.of(new DeliveryCreationDetails(" \t", "Test phone"), "recipient.name"),
                Arguments.of(new DeliveryCreationDetails("Test recipient", null), "recipient.phone"),
                Arguments.of(new DeliveryCreationDetails("Test recipient", ""), "recipient.phone"));
    }

    @Test
    void conflictingRequestsFromTwoServiceInstancesCreateOneWinnerAndOneConflictUnderTheDouble() throws Exception {
        SerialStoreDouble sharedStore = new SerialStoreDouble();
        AtomicInteger creations = new AtomicInteger();
        ConfirmedParcelCreation creator = command -> { creations.incrementAndGet(); return receipt(); };
        ConfirmedDeliveryService firstService = new ConfirmedDeliveryService(identity(), confirmation(), sharedStore, creator);
        ConfirmedDeliveryService secondService = new ConfirmedDeliveryService(identity(), confirmation(), sharedStore, creator);
        DeliveryCreationDetails changed = new DeliveryCreationDetails("Different recipient", "Different phone");
        CountDownLatch start = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { start.await(); return firstService.create(QUOTE, creationDetails()); });
            var second = executor.submit(() -> { start.await(); return secondService.create(QUOTE, changed); });
            start.countDown();
            List<DeliveryCreationResult> results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));

            assertEquals(1, results.stream().filter(DeliveryCreationResult.Created.class::isInstance).count());
            assertEquals(1, results.stream().filter(DeliveryCreationResult.Conflict.class::isInstance).count());
            assertEquals(1, creations.get());
            DeliveryCreationResult.Created winner = sharedStore.completed.get(QUOTE);
            assertSame(winner, firstService.create(QUOTE, winner.accepted().creationDetails()));
        }
    }

    @ParameterizedTest
    @MethodSource("mismatchedSnapshots")
    void verifiesAtomicSnapshotOwnerAndReferenceInsteadOfTrustingTheAdapter(IssuedQuoteSnapshot snapshot) {
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(),
                new SerialStoreDouble(new IssuedQuoteLookupResult.Found(snapshot)),
                command -> { throw new AssertionError("Mismatched snapshot must not create"); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(QUOTE, creationDetails()));

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, result.decision());
    }

    static Stream<IssuedQuoteSnapshot> mismatchedSnapshots() {
        return Stream.of(new IssuedQuoteSnapshot(QUOTE, "another-customer", details(), price("2.50")),
                new IssuedQuoteSnapshot("another-quote", CUSTOMER, details(), price("2.50")));
    }

    @Test
    void mismatchedCompletedReceiptIsNotDisclosedOrReplaced() {
        SerialStoreDouble store = new SerialStoreDouble();
        ConfirmedParcelCreation.Command foreign = new ConfirmedParcelCreation.Command(QUOTE, "another-customer",
                details(), price("2.50"), creationDetails());
        DeliveryCreationResult.Created otherReceipt = new DeliveryCreationResult.Created(foreign, receipt().receipt());
        store.completed.put(QUOTE, otherReceipt);
        ConfirmedDeliveryService service = new ConfirmedDeliveryService(identity(), confirmation(), store,
                command -> { throw new AssertionError("Mismatched receipt must not be replaced"); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                service.create(QUOTE, new DeliveryCreationDetails("Different recipient", "Different phone")));

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, result.decision());
        assertSame(otherReceipt, store.completed.get(QUOTE));
    }

    @Test
    void foreignOwnerDoesNotLearnWhetherTheirChangedDetailsConflictWithAnExistingResult() {
        SerialStoreDouble store = new SerialStoreDouble();
        ConfirmedDeliveryService ownerService = new ConfirmedDeliveryService(identity(), confirmation(), store, command -> receipt());
        ownerService.create(QUOTE, creationDetails());
        ConfirmedDeliveryService foreignService = new ConfirmedDeliveryService(
                () -> new CustomerIdentityProvider.Authenticated("another-customer"), confirmation(), store,
                command -> { throw new AssertionError("Foreign request must not create"); });

        DeliveryCreationResult.Rejected result = assertInstanceOf(DeliveryCreationResult.Rejected.class,
                foreignService.create(QUOTE, new DeliveryCreationDetails("Different recipient", "Different phone")));

        assertInstanceOf(QuoteConfirmationResult.QuoteNotFound.class, result.decision());
    }

    /** Test-only serialized store. This is not durable and cannot roll back a real parcel write. */
    private static final class SerialStoreDouble implements ConfirmedDeliveryStore {
        private final Map<String, DeliveryCreationResult.Created> completed = new HashMap<>();
        private final IssuedQuoteLookupResult snapshot;

        private SerialStoreDouble() {
            this(issued());
        }

        private SerialStoreDouble(IssuedQuoteLookupResult snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public synchronized DeliveryCreationResult confirmAtomically(CustomerIdentityProvider.Authenticated customer, String quote,
                                                                      Function<State, DeliveryCreationResult> decision) {
            DeliveryCreationResult.Created existing = completed.get(quote);
            DeliveryCreationResult result = decision.apply(new State(snapshot, Optional.ofNullable(existing)));
            if (result instanceof DeliveryCreationResult.Created created) {
                if (existing != null) {
                    assertSame(existing, created, "A completed result must not be overwritten");
                } else {
                    completed.put(quote, created);
                }
            }
            return result;
        }
    }
}
