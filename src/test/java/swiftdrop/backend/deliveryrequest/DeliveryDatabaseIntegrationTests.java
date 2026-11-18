package swiftdrop.backend.deliveryrequest;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import swiftdrop.backend.BackendApplication;
import swiftdrop.backend.deliveryrequest.persistence.JdbcConfirmedDeliveryStore;
import swiftdrop.backend.deliveryrequest.persistence.JdbcDeliveryRepository;
import swiftdrop.backend.parcel.CustomerSenderProfile;
import swiftdrop.backend.parcel.ParcelService;
import swiftdrop.backend.pricing.PricingRules;
import swiftdrop.backend.pricing.ZoneWeightRule;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Only scripts/test-delivery-postgres.ps1 may enable this disposable, loopback-only test database. */
@EnabledIfSystemProperty(named = "swiftdrop.test.postgres", matches = "true")
@SpringBootTest(classes = BackendApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate",
        "swiftdrop.delivery.persistence-enabled=true", "swiftdrop.delivery.quote-validity=PT5M",
        "swiftdrop.delivery.outbox-enabled=false", "spring.devtools.add-properties=false",
        "logging.level.root=WARN", "spring.jpa.show-sql=false", "debug=false", "trace=false",
        "logging.level.org.springframework.jdbc=OFF", "logging.level.org.hibernate.SQL=OFF",
        "spring.main.banner-mode=off"})
@Import(DeliveryDatabaseIntegrationTests.Fixtures.class)
class DeliveryDatabaseIntegrationTests {
    @org.springframework.beans.factory.annotation.Value("${local.server.port}") int serverPort;
    private static final String DATABASE = "jdbc" + ":postgresql:" + "//127.0.0.1:55439/swiftdrop_member2_test";
    private static final String INPUT = """
        {"pickupAddress":"Test pickup","dropoffAddress":"Test drop-off",
         "parcel":{"weightKg":"0.75","dimensionsCm":{"length":"25.5","width":"15","height":"10"}}}
        """;
    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry properties) {
        if (!Files.exists(Path.of("target/delivery-postgres/.swiftdrop-test-cluster"))) {
            throw new IllegalStateException("Isolated test cluster ownership marker is required; no database fallback is allowed");
        }
        properties.add("spring.datasource.url", () -> DATABASE);
        properties.add("spring.datasource.username", () -> "swiftdrop_test");
        properties.add("spring.datasource.password", () -> "");
        // Flyway can otherwise use a separate URL supplied by the workstation environment.
        properties.add("spring.flyway.url", () -> DATABASE);
        properties.add("spring.flyway.user", () -> "swiftdrop_test");
        properties.add("spring.flyway.password", () -> "");
        properties.add("spring.flyway.default-schema", () -> "public");
        properties.add("spring.flyway.schemas", () -> "public");
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired FixtureState fixtures;
    @Autowired ObjectMapper json;
    @Autowired ConfirmedDeliveryService creation;
    @Autowired QuoteConfirmationService confirmation;
    @Autowired JdbcConfirmedDeliveryStore store;
    @Autowired JdbcDeliveryRepository repository;
    @Autowired ParcelService parcels;
    @Autowired DeliveryCancellationService cancellation;
    @Autowired swiftdrop.backend.deliveryrequest.persistence.JdbcDeliveryCancellationStore cancellationStore;
    @Autowired Flyway managedMigrations;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    private MockMvc mvc;

    @BeforeEach
    void reset() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.execute("TRUNCATE delivery_outbox,parcel_confirmations,delivery_quotes,parcels RESTART IDENTITY CASCADE");
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("fixture-owner"));
        fixtures.pricing.set(snapshot("fixture-v1", "1.00"));
        fixtures.sender.set(Optional.of("Fixture Sender"));
        fixtures.clock.now.set(Instant.parse("2026-11-09T12:00:00Z"));
    }

    @AfterEach
    void removeTestTrigger() {
        jdbc.execute("DROP TRIGGER IF EXISTS fixture_outbox_failure ON delivery_outbox");
        jdbc.execute("DROP FUNCTION IF EXISTS fixture_fail_outbox()");
    }

    private String quote() throws Exception {
        String body = mvc.perform(post("/api/v1/customer/delivery-quotes").contentType("application/json").content(INPUT))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.fee.amount").value("2.88"))
                .andExpect(jsonPath("$.expiresAt").isString())
                .andReturn().getResponse().getContentAsString();
        return (String) json.readValue(body, Map.class).get("quoteId");
    }

    private String request(String quote, String name) {
        return "{\"quoteId\":\"" + quote + "\",\"recipient\":{\"name\":\"" + name + "\",\"phone\":\"Test phone\"}}";
    }

    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }

    @Test
    void realFrontendHttpFlowCreatesAndCancelsOneFixtureDeliveryInTheIsolatedDatabase() throws Exception {
        fixtures.clock.now.set(Instant.now());
        runFrontendHttpScenario("success");
        assertEquals(1, count("parcels"));
        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM parcels", String.class));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
    }

    @Test
    void realFrontendHttpFlowRefusesMissingAuthenticationAndPricingWithoutCreatingAnything() throws Exception {
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        fixtures.pricing.set(null);
        runFrontendHttpScenario("unavailable");
        assertEquals(0, count("delivery_quotes"));
        assertEquals(0, count("parcels"));
        assertEquals(0, count("delivery_outbox"));
    }

    private void runFrontendHttpScenario(String scenario) throws Exception {
        Path frontend = Path.of("..", "Frontend").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(frontend.resolve("node_modules")), "Sibling frontend dependencies are required for the local HTTP test");
        var builder = new ProcessBuilder("cmd.exe", "/c", "npm", "test", "--", "src/pages/Delivery.local-http.test.tsx");
        builder.directory(frontend.toFile()).redirectErrorStream(true);
        builder.environment().put("SWIFTDROP_LOCAL_HTTP_TEST", "true");
        builder.environment().put("SWIFTDROP_LOCAL_HTTP_PORT", Integer.toString(serverPort));
        builder.environment().put("SWIFTDROP_LOCAL_HTTP_SCENARIO", scenario);
        builder.environment().put("NO_COLOR", "1");
        Path output = Path.of("target", "frontend-http-" + scenario + ".log");
        builder.redirectOutput(output.toFile());
        var process = builder.start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Frontend local HTTP scenario timed out; inspect the ignored test log");
        }
        // Logs contain only test-fixture requests, never workstation datasource settings.
        assertEquals(0, process.exitValue(), () -> "Frontend local HTTP scenario failed: " +
                readLocalHttpLog(output));
    }

    private String readLocalHttpLog(Path output) {
        try { return Files.readString(output).replaceAll("(?i)(https?|jdbc):\\S+", "[address withheld]"); }
        catch (java.io.IOException ignored) { return "test output unavailable"; }
    }

    @Test
    void sharedInspectionScriptUsesReadOnlyTransactionAndPreservesParcelData() throws Exception {
        String reference = quote();
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json")
                .content(request(reference, "Inspection Fixture"))).andExpect(status().isCreated());
        var before = jdbc.queryForList("SELECT * FROM parcels ORDER BY id");
        String script = Files.readString(Path.of("scripts/inspect-shared-database.sql"));
        boolean sawReadOnly = false;
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection();
             var statement = connection.createStatement()) {
            boolean result = statement.execute(script);
            while (true) {
                if (result) {
                    try (var rows = statement.getResultSet()) {
                        if (rows.getMetaData().getColumnLabel(1).equals("read_only")) {
                            assertTrue(rows.next());
                            assertEquals("on", rows.getString("read_only"));
                            sawReadOnly = true;
                        }
                    }
                } else if (statement.getUpdateCount() == -1) {
                    break;
                }
                result = statement.getMoreResults();
            }
            // ROLLBACK must leave this connection outside the read-only transaction.
            try (var state = statement.executeQuery("SHOW transaction_read_only")) {
                assertTrue(state.next());
                assertEquals("off", state.getString(1));
            }
        }
        assertTrue(sawReadOnly);
        assertEquals(before, jdbc.queryForList("SELECT * FROM parcels ORDER BY id"));
        assertEquals(1, count("parcel_confirmations"));
    }

    @Test
    void customerStatusLookupIsMinimalOwnedAndReflectsCancellationInsteadOfCreationHistory() throws Exception {
        String tracking = createdTracking();
        mvc.perform(get("/api/v1/customer/deliveries/track/" + tracking))
                .andExpect(status().isOk()).andExpect(content().json("{\"trackingNumber\":\"" + tracking + "\",\"status\":\"CREATED\"}"))
                .andExpect(jsonPath("$.receiverName").doesNotExist()).andExpect(jsonPath("$.receiverAddress").doesNotExist())
                .andExpect(jsonPath("$.id").doesNotExist());
        cancellation.cancel(tracking);
        mvc.perform(get("/api/v1/customer/deliveries/track/" + tracking))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("different-owner"));
        mvc.perform(get("/api/v1/customer/deliveries/track/" + tracking))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DELIVERY_NOT_FOUND"));
        mvc.perform(get("/api/v1/customer/deliveries/track/missing"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DELIVERY_NOT_FOUND"));
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('fixture-query-legacy','Sender','Receiver','Address','PENDING')");
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("fixture-owner"));
        mvc.perform(get("/api/v1/customer/deliveries/track/fixture-query-legacy")).andExpect(status().isNotFound());
        fixtures.identity.set(new CustomerIdentityProvider.Unauthenticated());
        mvc.perform(get("/api/v1/customer/deliveries/track/" + tracking)).andExpect(status().isUnauthorized());
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        mvc.perform(get("/api/v1/customer/deliveries/track/" + tracking)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_UNAVAILABLE"));
    }

    @Test
    void cancellationDoesNotDependOnPricingOrSenderProfileButRefusesAnAmbientTransaction() throws Exception {
        String tracking = createdTracking();
        fixtures.pricing.set(null);
        fixtures.sender.set(Optional.empty());
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            assertThrows(IllegalStateException.class, () -> cancellationStore.cancelOwned(
                    new CustomerIdentityProvider.Authenticated("fixture-owner"), tracking));
            assertFalse(tx.isRollbackOnly());
            assertEquals("CREATED", jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
        });
        mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json")
                        .content("{\"trackingNumber\":\"" + tracking + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void failedCancellationWriteRollsBackAndReportsAnUnknownOutcomeWithoutDatabaseDetails() throws Exception {
        String tracking = createdTracking();
        jdbc.execute("CREATE FUNCTION fixture_fail_cancel() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture private storage detail'; END; $$");
        jdbc.execute("CREATE TRIGGER fixture_cancel_failure AFTER UPDATE ON parcels FOR EACH ROW EXECUTE FUNCTION fixture_fail_cancel()");
        try {
            String body = mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json")
                            .content("{\"trackingNumber\":\"" + tracking + "\"}"))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("OUTCOME_UNKNOWN"))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(body.contains("fixture private storage detail"));
            assertEquals("CREATED", jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS fixture_cancel_failure ON parcels");
            jdbc.execute("DROP FUNCTION IF EXISTS fixture_fail_cancel()");
        }
        assertEquals(new DeliveryCancellationResult.Cancelled(tracking), cancellation.cancel(tracking));
    }

    @Test
    void cancelsOwnedPrePickupDeliveriesAndReplaysWithoutChangingAcceptedHistory() throws Exception {
        for (String initial : List.of("CREATED", "PENDING")) {
            String quote = quote();
            String body = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json")
                            .content(request(quote, "Recipient")))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            String tracking = (String) json.readValue(body, Map.class).get("trackingNumber");
            jdbc.update("UPDATE parcels SET status=? WHERE tracking_number=?", initial, tracking);
            var accepted = jdbc.queryForMap("SELECT * FROM parcel_confirmations WHERE quote_id=?", UUID.fromString(quote));
            for (int attempt = 0; attempt < 2; attempt++) {
                mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json")
                                .content("{\"trackingNumber\":\"" + tracking + "\"}"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                        .andExpect(jsonPath("$.trackingNumber").value(tracking));
            }
            mvc.perform(get("/api/parcels/track/" + tracking)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
            assertEquals(accepted, jdbc.queryForMap("SELECT * FROM parcel_confirmations WHERE quote_id=?", UUID.fromString(quote)));
            // A creation retry remains a historical receipt; it must never recreate/reopen the parcel.
            mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                    .andExpect(status().isCreated()).andExpect(content().json(body));
            assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.update("UPDATE parcels SET status='PICKED_UP' WHERE tracking_number=?", tracking));
        }
        assertEquals(2, count("parcels"));
        assertEquals(2, count("parcel_confirmations"));
        assertEquals(2, count("delivery_outbox"));
    }

    private String createdTracking() throws Exception {
        String quote = quote();
        String body = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return (String) json.readValue(body, Map.class).get("trackingNumber");
    }

    @Test
    void cancellationRejectsEveryPostPickupStateAndCannotResetPickupHistory() throws Exception {
        for (String state : List.of("PICKED_UP", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED")) {
            String tracking = createdTracking();
            jdbc.update("UPDATE parcels SET status=? WHERE tracking_number=?", state, tracking);
            mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json")
                            .content("{\"trackingNumber\":\"" + tracking + "\"}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DELIVERY_NOT_CANCELLABLE"));
            assertEquals(state, jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.update("UPDATE parcels SET status='PENDING' WHERE tracking_number=?", tracking));
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.update("UPDATE parcels SET status='CANCELLED' WHERE tracking_number=?", tracking));
        }
    }

    @Test
    void legacyParcelStatusFlowsAndReadsArePreservedWithoutExposingConfirmedCustomers() throws Exception {
        String confirmed = createdTracking();
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('fixture-compatibility','Sender','Receiver','Address','PENDING')");
        // The legacy module did not promise terminal/cancellation transitions; do not impose Member 2's policy on it.
        for (String state : List.of("PICKED_UP", "CANCELLED", "DELIVERED", "PENDING")) {
            assertEquals(1, jdbc.update("UPDATE parcels SET status=? WHERE tracking_number='fixture-compatibility'", state));
        }
        var legacyController = new swiftdrop.backend.parcel.ParcelController(parcels,
                new swiftdrop.backend.deliveryrequest.api.DeliveryAccess(() -> new CustomerIdentityProvider.Unavailable(), false));
        var legacyApi = MockMvcBuilders.standaloneSetup(legacyController)
                .setControllerAdvice(new swiftdrop.backend.deliveryrequest.api.DeliveryApiErrors()).build();
        legacyApi.perform(get("/api/parcels")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].trackingNumber").value("fixture-compatibility"));
        legacyApi.perform(get("/api/parcels/track/fixture-compatibility")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        legacyApi.perform(get("/api/parcels/track/"+confirmed)).andExpect(status().isNotFound());
        legacyApi.perform(post("/api/parcels").contentType("application/json").content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void cancellationRequiresRealOwnerAndDoesNotExposeMissingForeignOrLegacyRows() throws Exception {
        String tracking = createdTracking();
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("foreign-owner"));
        for (String reference : List.of(tracking, "missing")) {
            mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json")
                            .content("{\"trackingNumber\":\"" + reference + "\",\"customerId\":\"fixture-owner\"}"))
                    .andExpect(status().isNotFound());
        }
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('legacy-cancel','Sender','Receiver','Address','PENDING')");
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("fixture-owner"));
        mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json").content("{\"trackingNumber\":\"legacy-cancel\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json").content("{}"))
                .andExpect(status().isUnprocessableEntity());
        fixtures.identity.set(new CustomerIdentityProvider.Unauthenticated());
        mvc.perform(post("/api/v1/customer/deliveries/cancel").contentType("application/json").content("{\"trackingNumber\":\"" + tracking + "\"}"))
                .andExpect(status().isUnauthorized());
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        mvc.perform(post("/api/v1/customer/deliveries/cancel").header("Authorization", "Bearer test-only-untrusted")
                        .contentType("application/json").content("{\"trackingNumber\":\"" + tracking + "\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AUTHENTICATION_UNAVAILABLE"));
        assertEquals("CREATED", jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
    }

    @Test
    void concurrentCancellationRequestsAllReplayTheSameCancelledDelivery() throws Exception {
        String tracking = createdTracking();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = java.util.stream.IntStream.range(0, 4).mapToObj(i -> pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return cancellation.cancel(tracking);
            })).toList();
            start.countDown();
            for (var task : tasks) assertEquals(new DeliveryCancellationResult.Cancelled(tracking), task.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, count("parcels"));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
    }

    @Test
    void cancellationWaitsForConcurrentPickupAndThenRefusesToCancel() throws Exception {
        String tracking = createdTracking();
        var pickupLocked = new CountDownLatch(1);
        var finishPickup = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var pickup = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                    .executeWithoutResult(tx -> {
                        jdbc.update("UPDATE parcels SET status='PICKED_UP' WHERE tracking_number=?", tracking);
                        pickupLocked.countDown();
                        try { assertTrue(finishPickup.await(5, TimeUnit.SECONDS)); }
                        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new RuntimeException(ex); }
                    }));
            assertTrue(pickupLocked.await(5, TimeUnit.SECONDS));
            var cancel = pool.submit(() -> cancellation.cancel(tracking));
            try {
                assertThrows(java.util.concurrent.TimeoutException.class, () -> cancel.get(150, TimeUnit.MILLISECONDS));
            } finally { finishPickup.countDown(); }
            pickup.get(10, TimeUnit.SECONDS);
            assertEquals(new DeliveryCancellationResult.NotCancellable(swiftdrop.backend.parcel.ParcelStatus.PICKED_UP),
                    cancel.get(10, TimeUnit.SECONDS));
        } finally { finishPickup.countDown(); }
        assertEquals("PICKED_UP", jdbc.queryForObject("SELECT status FROM parcels WHERE tracking_number=?", String.class, tracking));
    }

    @Test
    void applicationAndMigrationConnectionsAreBothPinnedToTheIsolatedDatabase() throws Exception {
        assertEquals("swiftdrop_member2_test", jdbc.queryForObject("SELECT current_database()", String.class));
        try (var connection = managedMigrations.getConfiguration().getDataSource().getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT current_database()")) {
            assertTrue(result.next());
            assertEquals("swiftdrop_member2_test", result.getString(1));
        }
    }

    @Test
    void confirmationRefusesAnAmbientTransactionBeforeAnyCreationWork() throws Exception {
        String quote = quote();
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        outer.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () -> store.confirmAtomically(
                    new CustomerIdentityProvider.Authenticated("fixture-owner"), quote,
                    state -> { fail("Decision must not run in a caller-owned transaction"); return null; }));
            assertFalse(status.isRollbackOnly());
            assertEquals(0, count("parcels"));
            assertEquals(0, count("parcel_confirmations"));
            assertEquals(0, count("delivery_outbox"));
        });
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isCreated());
    }

    @Test
    void issuesPersistsConfirmsAndReplaysAnOwnedDeliveryWithOneOutboxRecord() throws Exception {
        String quote = quote();
        assertEquals(1, count("delivery_quotes"));
        assertEquals(0, count("parcels"));
        String first = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.fee.amount").value("2.88")).andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.deliveryId").isString())
                .andReturn().getResponse().getContentAsString();
        String replay = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertEquals(first, replay);
        assertEquals(1, count("parcels"));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
        assertEquals("CREATED", jdbc.queryForObject("SELECT status FROM parcels", String.class));
        mvc.perform(get("/api/v1/customer/deliveries/by-quote/" + quote)).andExpect(status().isOk());
    }

    @Test
    void changedPriceRequiresAStoredReplacementAndANewConfirmation() throws Exception {
        String quote = quote();
        fixtures.pricing.set(snapshot("fixture-v2", "2.00"));
        String body = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("QUOTE_PRICE_CHANGED"))
                .andExpect(jsonPath("$.revisedQuote.fee.amount").value("3.88"))
                .andReturn().getResponse().getContentAsString();
        assertEquals(0, count("parcels"));
        Map<?,?> replacement = (Map<?,?>) json.readValue(body, Map.class).get("revisedQuote");
        String revised = (String) replacement.get("quoteId");
        assertNotEquals(quote, revised);
        assertEquals(2, count("delivery_quotes"));
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(revised, "Recipient")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.fee.amount").value("3.88"));
    }

    @Test
    void foreignCustomerCannotConfirmRetrieveOrListAnotherCustomersDelivery() throws Exception {
        String quote = quote();
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("different-owner"));
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/deliveries/by-quote/" + quote)).andExpect(status().isNotFound());
        mvc.perform(get("/api/parcels")).andExpect(status().isOk()).andExpect(content().json("[]"));
        assertEquals(0, count("parcels"));
    }

    @Test
    void changedRecipientConflictsWithoutCreatingAnotherParcel() throws Exception {
        String quote = quote();
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient"))).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Different recipient")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFIRMATION_CONFLICT"));
        assertEquals(1, count("parcels"));
    }

    @Test
    void simultaneousTransactionsForOneQuoteReturnOnePersistedParcel() throws Exception {
        String quote = quote();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<java.util.concurrent.Future<DeliveryCreationResult>>();
            for (int i=0;i<4;i++) tasks.add(executor.submit(() -> { start.await(); return creation.create(quote, new DeliveryCreationDetails("Recipient", "Test phone")); }));
            start.countDown();
            Long parcelId = null;
            for (var task : tasks) {
                var result = assertInstanceOf(DeliveryCreationResult.Created.class, task.get(20, TimeUnit.SECONDS));
                if (parcelId == null) parcelId = result.parcel().parcelId();
                assertEquals(parcelId, result.parcel().parcelId());
            }
        }
        assertEquals(1, count("parcels"));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
    }

    @Test
    void failureAfterParcelInsertionRollsBackTheEntireCreation() throws Exception {
        String quote = quote();
        ConfirmedDeliveryService failing = new ConfirmedDeliveryService(() -> new CustomerIdentityProvider.Authenticated("fixture-owner"),
                confirmation, store, command -> { parcels.createConfirmed(command); throw new IllegalStateException("Fixture failure after insert"); });
        assertThrows(IllegalStateException.class, () -> failing.create(quote, new DeliveryCreationDetails("Recipient", "Test phone")));
        assertEquals(0, count("parcels"));
        assertEquals(0, count("parcel_confirmations"));
        assertEquals(0, count("delivery_outbox"));
        assertInstanceOf(DeliveryCreationResult.Created.class, creation.create(quote, new DeliveryCreationDetails("Recipient", "Test phone")));
    }

    @Test
    void aUniqueConflictRetriesOnlyAfterRollbackAndStillCreatesOneConfirmedParcel() throws Exception {
        String quote = quote();
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('collision-fixture','Sender','Receiver','Address','PENDING')");
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        ConfirmedDeliveryService retrying = new ConfirmedDeliveryService(
                () -> new CustomerIdentityProvider.Authenticated("fixture-owner"), confirmation, store, command -> {
            if (attempts.incrementAndGet() == 1) {
                jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('collision-fixture','Sender','Receiver','Address','CREATED')");
            }
            return parcels.createConfirmed(command);
        });
        assertInstanceOf(DeliveryCreationResult.Created.class, retrying.create(quote, new DeliveryCreationDetails("Recipient", "Test phone")));
        assertEquals(2, attempts.get());
        assertEquals(2, count("parcels"));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
    }

    @Test
    void outboxWriteFailureAlsoRollsBackParcelAndConfirmation() throws Exception {
        String quote = quote();
        jdbc.execute("CREATE FUNCTION fixture_fail_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture failure'; END; $$");
        jdbc.execute("CREATE TRIGGER fixture_outbox_failure BEFORE INSERT ON delivery_outbox FOR EACH ROW EXECUTE FUNCTION fixture_fail_outbox()");
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("OUTCOME_UNKNOWN"));
        assertEquals(0, count("parcels"));
        assertEquals(0, count("parcel_confirmations"));
    }

    @Test
    void expiryBlocksFirstCreationButNeverBlocksReplayOfACompletedDelivery() throws Exception {
        String quote = quote();
        fixtures.clock.now.set(fixtures.clock.instant().plus(Duration.ofMinutes(10)));
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("QUOTE_EXPIRED"));
        assertEquals(0, count("parcels"));
        fixtures.clock.now.set(Instant.parse("2026-11-09T12:00:00Z"));
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient"))).andExpect(status().isCreated());
        fixtures.clock.now.set(fixtures.clock.instant().plus(Duration.ofDays(1)));
        fixtures.pricing.set(null);
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient"))).andExpect(status().isCreated());
        assertEquals(1, count("parcels"));
    }

    @Test
    void legacyRoutesRefuseAllDirectWritesAndExposeOnlyOwnedConfirmedParcels() throws Exception {
        String quote = quote();
        String receipt = mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json")
                        .content(request(quote, "Recipient")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String tracking = (String) json.readValue(receipt, Map.class).get("trackingNumber");
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('fixture-legacy','Sender','Receiver','Address','PENDING')");
        mvc.perform(get("/api/parcels")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].trackingNumber").value(tracking));
        mvc.perform(get("/api/parcels/track/" + tracking)).andExpect(status().isOk())
                .andExpect(jsonPath("$.receiverName").value("Recipient")).andExpect(jsonPath("$.status").value("CREATED"));
        mvc.perform(get("/api/parcels/track/fixture-legacy")).andExpect(status().isNotFound());
        fixtures.identity.set(new CustomerIdentityProvider.Authenticated("different-owner"));
        mvc.perform(get("/api/parcels/track/" + tracking)).andExpect(status().isNotFound());
        fixtures.identity.set(new CustomerIdentityProvider.Unauthenticated());
        mvc.perform(get("/api/parcels")).andExpect(status().isUnauthorized());
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        mvc.perform(get("/api/parcels")).andExpect(status().isServiceUnavailable());
        for (var identity : List.of(new CustomerIdentityProvider.Authenticated("fixture-owner"),
                new CustomerIdentityProvider.Unauthenticated(), new CustomerIdentityProvider.Unavailable())) {
            fixtures.identity.set(identity);
            mvc.perform(post("/api/parcels").contentType("application/json").content("{\"status\":\"DELIVERED\"}"))
                    .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LEGACY_CREATION_DISABLED"));
        }
        assertEquals(2, count("parcels"));
        assertEquals(1, count("parcel_confirmations"));
        assertEquals(1, count("delivery_outbox"));
    }

    @Test
    void missingAuthenticationAndBogusBearerNeverGrantAccessAndLegacyCreationIsGone() throws Exception {
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        mvc.perform(post("/api/v1/customer/delivery-quotes").header("Authorization", "Bearer untrusted-test-value")
                        .contentType("application/json").content(INPUT))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AUTHENTICATION_UNAVAILABLE"));
        mvc.perform(post("/api/parcels").contentType("application/json").content("{\"id\":1,\"status\":\"DELIVERED\"}"))
                .andExpect(status().isGone());
        fixtures.identity.set(new CustomerIdentityProvider.Unauthenticated());
        mvc.perform(post("/api/v1/customer/delivery-quotes").contentType("application/json").content(INPUT)).andExpect(status().isUnauthorized());
        assertEquals(0, count("delivery_quotes"));
        assertEquals(0, count("parcels"));
    }

    @Test
    void missingPricingOrProfileNeverFabricatesAQuoteOrParcel() throws Exception {
        fixtures.pricing.set(null);
        mvc.perform(post("/api/v1/customer/delivery-quotes").contentType("application/json").content(INPUT))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PRICING_UNAVAILABLE"));
        assertEquals(0, count("delivery_quotes"));
        fixtures.pricing.set(snapshot("fixture-v1", "1.00"));
        String quote = quote();
        fixtures.sender.set(Optional.empty());
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isServiceUnavailable());
        assertEquals(0, count("parcels"));
    }

    @Test
    void validatesFieldsAndRejectsUnsupportedLocationsWithoutIssuingQuotes() throws Exception {
        mvc.perform(post("/api/v1/customer/delivery-quotes").contentType("application/json").content(INPUT.replace("0.75", "0")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fieldErrors[0].field").value("parcel.weightKg"));
        mvc.perform(post("/api/v1/customer/delivery-quotes").contentType("application/json").content(INPUT.replace("Test pickup", "Unknown")))
                .andExpect(status().isUnprocessableEntity());
        assertEquals(0, count("delivery_quotes"));
    }

    @Test
    void databaseRejectsQuoteMutationAndDuplicateConfirmationLinks() throws Exception {
        String quote = quote();
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("UPDATE delivery_quotes SET customer_id='different-owner' WHERE id=?", UUID.fromString(quote)));
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient"))).andExpect(status().isCreated());
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('fixture-second','Sender','Recipient','Drop-off','CREATED')");
        Long second = jdbc.queryForObject("SELECT id FROM parcels WHERE tracking_number='fixture-second'", Long.class);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
            INSERT INTO parcel_confirmations(parcel_id,quote_id,accepted_fee_amount,accepted_fee_currency,recipient_name,recipient_phone,confirmed_at)
            SELECT ?,quote_id,accepted_fee_amount,accepted_fee_currency,recipient_name,recipient_phone,confirmed_at FROM parcel_confirmations
            """, second));
        assertEquals(1, count("parcel_confirmations"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("DELETE FROM parcel_confirmations WHERE quote_id=?", UUID.fromString(quote)));
    }

    @Test
    void anUnmanagedLegacySchemaRequiresExplicitVerifiedBaselining() {
        String schema = "fixture_unmanaged_legacy";
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        jdbc.execute("CREATE SCHEMA " + schema);
        var source = new DriverManagerDataSource(DATABASE + "?currentSchema=" + schema, "swiftdrop_test", "");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V1__parcel_baseline.sql")).execute(source);
        JdbcTemplate legacy = new JdbcTemplate(source);
        legacy.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('unmanaged-legacy','Sender','Receiver','Address','PENDING')");
        var before = legacy.queryForMap("SELECT * FROM parcels");
        Flyway migration = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).baselineOnMigrate(false).baselineVersion("1").load();
        assertThrows(org.flywaydb.core.api.FlywayException.class, migration::migrate);
        migration.baseline();
        migration.migrate();
        assertEquals(before, legacy.queryForMap("SELECT * FROM parcels"));
        assertEquals(0, legacy.queryForObject("SELECT count(*) FROM parcel_confirmations", Long.class));
        jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
    }

    @Test
    void explicitBaselineAndGroupedMigrationsPreserveAllLegacyRowsAndRollbackOnFailure() {
        String schema = "fixture_atomic_adoption";
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        jdbc.execute("CREATE SCHEMA " + schema);
        var source = new DriverManagerDataSource(DATABASE + "?currentSchema=" + schema, "swiftdrop_test", "");
        var legacy = new JdbcTemplate(source);
        try {
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ClassPathResource("db/migration/V1__parcel_baseline.sql")).execute(source);
            int id = 0;
            for (String state : List.of("PENDING", "PICKED_UP", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED")) {
                legacy.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status,created_at) VALUES (?,?,?,?,?,?)",
                        "fixture-adoption-" + ++id, "N".repeat(255), "é".repeat(255), "配送".repeat(127) + "X", state,
                        id % 2 == 0 ? null : java.sql.Timestamp.valueOf("2024-01-02 03:04:05.123456"));
            }
            var before = legacy.queryForList("SELECT * FROM parcels ORDER BY id");
            var baseline = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).baselineVersion("1").group(true).load();
            baseline.baseline();
            assertEquals(1, legacy.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='1' AND type='BASELINE' AND checksum IS NULL AND success", Integer.class));
            var abort = new org.flywaydb.core.api.callback.Callback() {
                public boolean supports(org.flywaydb.core.api.callback.Event event, org.flywaydb.core.api.callback.Context context) {
                    return event == org.flywaydb.core.api.callback.Event.BEFORE_EACH_MIGRATE;
                }
                public boolean canHandleInTransaction(org.flywaydb.core.api.callback.Event event, org.flywaydb.core.api.callback.Context context) { return true; }
                public String getCallbackName() { return "fixture rollback check"; }
                public void handle(org.flywaydb.core.api.callback.Event event, org.flywaydb.core.api.callback.Context context) {
                    if ("5".equals(context.getMigrationInfo().getVersion().toString())) {
                        throw new org.flywaydb.core.api.FlywayException("Fixture failure before V5");
                    }
                }
            };
            var failing = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).group(true).callbacks(abort).load();
            assertThrows(org.flywaydb.core.api.FlywayException.class, failing::migrate);
            assertEquals(before, legacy.queryForList("SELECT * FROM parcels ORDER BY id"));
            assertEquals(1, legacy.queryForObject("SELECT count(*) FROM flyway_schema_history", Integer.class));
            assertNull(legacy.queryForObject("SELECT to_regclass('" + schema + ".delivery_quotes')::text", String.class));
            assertEquals(3, legacy.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name='parcels' AND column_name IN ('sender_name','receiver_name','receiver_address') AND data_type='character varying' AND character_maximum_length=255", Integer.class, schema));
            assertEquals(4, baseline.migrate().migrationsExecuted);
            baseline.validate();
            assertEquals(List.of("1", "2", "3", "4", "5"), legacy.queryForList("SELECT version FROM flyway_schema_history ORDER BY installed_rank", String.class));
            assertEquals(0, legacy.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE NOT success", Integer.class));
            assertEquals(before, legacy.queryForList("SELECT * FROM parcels ORDER BY id"));
            assertEquals(0, baseline.migrate().migrationsExecuted);
        } finally { jdbc.execute("DROP SCHEMA " + schema + " CASCADE"); }
    }

    @Test
    void observedSharedSchemaUpgradesLocallyWithoutChangingExistingParcelOrIdentity() {
        String schema = "fixture_observed_neon";
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        jdbc.execute("CREATE SCHEMA " + schema);
        var source = new DriverManagerDataSource(DATABASE + "?currentSchema=" + schema, "swiftdrop_test", "");
        var legacy = new JdbcTemplate(source);
        try {
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ClassPathResource("db/observed-neon-parcels.sql")).execute(source);
            legacy.update("""
                INSERT INTO parcels(created_at,receiver_address,receiver_name,sender_name,status,tracking_number)
                VALUES ('2026-01-02 03:04:05.123456','Fixture address','Fixture recipient','Fixture sender','PENDING','observed-fixture')
                """);
            var before = legacy.queryForMap("SELECT * FROM parcels");
            String sequence = legacy.queryForObject("SELECT pg_get_serial_sequence('parcels','id')", String.class);
            Flyway migration = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).baselineVersion("1").group(true).load();
            assertThrows(org.flywaydb.core.api.FlywayException.class, migration::migrate);
            migration.baseline();
            assertEquals(4, migration.migrate().migrationsExecuted);
            migration.validate();
            assertEquals(before, legacy.queryForMap("SELECT * FROM parcels"));
            assertEquals(sequence, legacy.queryForObject("SELECT pg_get_serial_sequence('parcels','id')", String.class));
            assertEquals(1, legacy.queryForObject("""
                SELECT count(*) FROM pg_constraint co JOIN pg_namespace n ON n.oid=co.connamespace
                WHERE n.nspname=? AND co.conname='uk5986nteqj676egvvjafy2up8d'
                """, Integer.class, schema));
            assertEquals(0, legacy.queryForObject("SELECT count(*) FROM delivery_quotes", Integer.class));
            assertEquals(0, legacy.queryForObject("SELECT count(*) FROM parcel_confirmations", Integer.class));
            assertEquals(0, legacy.queryForObject("SELECT count(*) FROM delivery_outbox", Integer.class));
            Long nextId = legacy.queryForObject("""
                INSERT INTO parcels(receiver_address,receiver_name,sender_name,status,tracking_number)
                VALUES ('Fixture new address','Fixture recipient','Fixture sender','CREATED','observed-fixture-new') RETURNING id
                """, Long.class);
            assertEquals(2L, nextId);
            assertEquals(0, migration.migrate().migrationsExecuted);
        } finally {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void baselineUpgradePreservesLegacyRowsAndCanBeRunAgainWithoutChanges() {
        String schema = "fixture_legacy_upgrade";
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        var source = new DriverManagerDataSource(DATABASE + "?currentSchema=" + schema, "swiftdrop_test", "");
        Flyway first = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("1").load();
        first.migrate();
        JdbcTemplate legacy = new JdbcTemplate(source);
        legacy.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status,created_at) VALUES ('legacy-tracking','Legacy Sender','Legacy Receiver','Legacy Address','PENDING',TIMESTAMP '2024-01-02 03:04:05')");
        var before = legacy.queryForMap("SELECT * FROM parcels");
        Flyway upgraded = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).load();
        upgraded.migrate();
        assertEquals(before, legacy.queryForMap("SELECT * FROM parcels"));
        assertEquals(0, legacy.queryForObject("SELECT count(*) FROM parcel_confirmations", Long.class));
        assertEquals(0, upgraded.migrate().migrationsExecuted);
        jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
    }

    @Test
    void publicEstimateIsIndicativeOnlyAndNeverCreatesAnIssuedQuote() throws Exception {
        String input = "{\"pickupCity\":\"Test pickup\",\"dropoffCity\":\"Test drop-off\",\"weightKg\":\"0.75\"}";
        fixtures.identity.set(new CustomerIdentityProvider.Unavailable());
        mvc.perform(post("/api/v1/delivery-estimates").contentType("application/json").content(input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.indicative").value(true))
                .andExpect(jsonPath("$.fee.amount").value("2.88"));
        fixtures.pricing.set(null);
        mvc.perform(post("/api/v1/delivery-estimates").contentType("application/json").content(input))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PRICING_UNAVAILABLE"));
        assertEquals(0, count("delivery_quotes"));
        assertEquals(0, count("parcels"));
    }

    @Test
    void databaseRejectsNonFiniteQuantitiesAndAcceptedFeeMismatch() throws Exception {
        String quote = quote();
        for (String invalid : List.of("NaN", "Infinity", "-Infinity", "0", "-1")) {
            assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
                INSERT INTO delivery_quotes SELECT ?,customer_id,pickup_address,dropoff_address,?::numeric,
                length_cm,width_cm,height_cm,pickup_zone_id,dropoff_zone_id,configuration_revision,
                fee_amount,fee_currency,issued_at,expires_at FROM delivery_quotes WHERE id=?
                """, UUID.randomUUID(), invalid, UUID.fromString(quote)));
        }
        jdbc.update("INSERT INTO parcels(tracking_number,sender_name,receiver_name,receiver_address,status) VALUES ('fixture-fee-check','Sender','Recipient','Drop-off','CREATED')");
        Long parcel = jdbc.queryForObject("SELECT id FROM parcels WHERE tracking_number='fixture-fee-check'", Long.class);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
            INSERT INTO parcel_confirmations(parcel_id,quote_id,accepted_fee_amount,accepted_fee_currency,recipient_name,recipient_phone,confirmed_at)
            VALUES (?,?,9999,'USD','Recipient','Test phone',CURRENT_TIMESTAMP)
            """, parcel, UUID.fromString(quote)));
        assertEquals(0, count("parcel_confirmations"));
    }

    @Test
    void outboxRetriesTheSameEventIdAndMarksOnlyBrokerConfirmedRowsPublished() throws Exception {
        String quote = quote();
        mvc.perform(post("/api/v1/customer/deliveries").contentType("application/json").content(request(quote, "Recipient")))
                .andExpect(status().isCreated());
        var rabbit = org.mockito.Mockito.mock(org.springframework.amqp.rabbit.core.RabbitTemplate.class);
        List<String> sentIds = new ArrayList<>();
        org.mockito.Mockito.doAnswer(invocation -> {
            var correlation = invocation.getArgument(4, org.springframework.amqp.rabbit.connection.CorrelationData.class);
            sentIds.add(correlation.getId());
            var processor = invocation.getArgument(3, org.springframework.amqp.core.MessagePostProcessor.class);
            var message = processor.postProcessMessage(new org.springframework.amqp.core.Message(new byte[0]));
            assertEquals(correlation.getId(), message.getMessageProperties().getMessageId());
            if (sentIds.size() == 1) throw new org.springframework.amqp.AmqpException("Fixture broker failure");
            correlation.getFuture().complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(org.mockito.ArgumentMatchers.eq(swiftdrop.backend.shared.config.RabbitConfig.EXCHANGE),
                org.mockito.ArgumentMatchers.eq(swiftdrop.backend.shared.config.RabbitConfig.PARCEL_CREATED_KEY),
                org.mockito.ArgumentMatchers.any(swiftdrop.backend.parcel.event.ParcelCreatedEvent.class),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.core.MessagePostProcessor.class),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
        var dispatcher = new swiftdrop.backend.deliveryrequest.persistence.DeliveryOutboxPublisher(jdbc, rabbit, transactionManager);
        dispatcher.dispatch();
        assertEquals(1, jdbc.queryForObject("SELECT attempts FROM delivery_outbox", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM delivery_outbox WHERE published_at IS NOT NULL", Long.class));
        dispatcher.dispatch();
        dispatcher.dispatch();
        assertEquals(2, sentIds.size());
        assertEquals(sentIds.get(0), sentIds.get(1));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM delivery_outbox WHERE published_at IS NOT NULL", Long.class));
    }

    static DeliveryPricingConfigurationProvider.Snapshot snapshot(String revision, String base) {
        PricingRules rules = new PricingRules(Currency.getInstance("USD"), 2, RoundingMode.HALF_UP,
                List.of(new ZoneWeightRule("A", "B", BigDecimal.ZERO, BigDecimal.TEN,
                        new BigDecimal(base), new BigDecimal("2.50"))));
        return new DeliveryPricingConfigurationProvider.Snapshot(revision, (pickup, dropOff) -> {
            if (!pickup.equals("Test pickup")) return new ZoneResolution.Unsupported(ZoneResolution.Location.PICKUP);
            if (!dropOff.equals("Test drop-off")) return new ZoneResolution.Unsupported(ZoneResolution.Location.DROP_OFF);
            return new ZoneResolution.Resolved("A", "B");
        }, rules);
    }

    static class FixtureClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-09T12:00:00Z"));
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
    static class FixtureState {
        final AtomicReference<CustomerIdentityProvider.Identity> identity = new AtomicReference<>(new CustomerIdentityProvider.Unavailable());
        final AtomicReference<DeliveryPricingConfigurationProvider.Snapshot> pricing = new AtomicReference<>();
        final AtomicReference<Optional<String>> sender = new AtomicReference<>(Optional.empty());
        final FixtureClock clock = new FixtureClock();
    }
    @TestConfiguration
    static class Fixtures {
        @Bean FixtureState fixtureState() { return new FixtureState(); }
        @Bean @Primary CustomerIdentityProvider fixtureIdentity(FixtureState state) { return state.identity::get; }
        @Bean @Primary DeliveryPricingConfigurationProvider fixturePricing(FixtureState state) { return () -> Optional.ofNullable(state.pricing.get()); }
        @Bean @Primary CustomerSenderProfile fixtureProfile(FixtureState state) { return owner -> state.sender.get(); }
        @Bean @Primary Clock fixtureClock(FixtureState state) { return state.clock; }
    }
}
