package swiftdrop.backend.courier;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.UUID;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static swiftdrop.backend.courier.CourierModels.*;

// Opt in to a disposable LOCAL database only. No shared/cloud database allowed.
@EnabledIfEnvironmentVariable(named = "COURIER_TEST_DATABASE_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/.*")
class CourierPostgresTest {
    JdbcTemplate admin, jdbc;
    String schema;
    TransactionTemplate tx;
    CourierService service;
    ApplicationEventPublisher events;
    @BeforeEach void setup() {
        String url = System.getenv("COURIER_TEST_DATABASE_URL");
        String user = System.getenv().getOrDefault("COURIER_TEST_DATABASE_USER", "courier_test");
        String password = System.getenv().getOrDefault("COURIER_TEST_DATABASE_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "courier_test_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE SCHEMA " + schema);
        var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE parcels (id BIGINT PRIMARY KEY,tracking_number VARCHAR(50),receiver_name VARCHAR(120),receiver_address VARCHAR(255))");
        new ResourceDatabasePopulator(new ClassPathResource("courier/schema.sql")).execute(source);
        jdbc.update("INSERT INTO parcels VALUES (5,'SD-TEST','Recipient','Address')");
        jdbc.update("INSERT INTO courier_profiles(id,user_subject) VALUES (1,'courier-a'),(2,'courier-b')");
        jdbc.update("INSERT INTO courier_deliveries(id,parcel_id,courier_id,scheduled_date) VALUES (1,5,1,?)", LocalDate.now());
        events = mock(ApplicationEventPublisher.class);
        service = new CourierService(new CourierRepository(jdbc), events);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @AfterEach void cleanup() { if (admin != null && schema != null) admin.execute("DROP SCHEMA " + schema + " CASCADE"); }
    Delivery move(CourierStatus status, long version, String name, UUID proof) {
        return tx.execute(ignored -> service.update("courier-a", 1, new StatusUpdate(status, version, name, "Test note", null, proof)));
    }
    @Test void realSqlSupportsOwnershipProgressionProofHistoryAndEvents() throws Exception {
        assertEquals(1, service.list("courier-a", LocalDate.now()).size());
        assertTrue(service.list("courier-b", LocalDate.now()).isEmpty());
        assertThrows(CourierException.class, () -> service.get("courier-b", 1));
        assertThrows(CourierException.class, () -> tx.execute(ignored -> service.update("courier-b", 1, new StatusUpdate(CourierStatus.PICKED_UP, 0L, null, null, null, null))));
        assertEquals(1, move(CourierStatus.PICKED_UP, 0, null, null).version());
        assertThrows(CourierException.class, () -> move(CourierStatus.IN_TRANSIT, 0, null, null));
        move(CourierStatus.IN_TRANSIT, 1, null, null);
        move(CourierStatus.OUT_FOR_DELIVERY, 2, null, null);
        var bytes = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        UUID proof = tx.execute(ignored -> service.upload("courier-a", 1, new MockMultipartFile("file", "photo.png", "image/png", bytes.toByteArray())));
        assertArrayEquals(bytes.toByteArray(), service.proof("courier-a", 1, proof).content());
        assertThrows(CourierException.class, () -> service.proof("courier-b", 1, proof));
        Delivery complete = move(CourierStatus.DELIVERED, 3, null, proof);
        assertNotNull(complete.completedAt()); assertEquals(CourierStatus.DELIVERED, complete.status());
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM courier_status_history", Integer.class));
        verify(events, times(4)).publishEvent(any(StatusChanged.class));
    }
    @Test void failedEventRollsBackStatusAndHistory() {
        doThrow(new IllegalStateException("Test event failure")).when(events).publishEvent(any(StatusChanged.class));
        assertThrows(IllegalStateException.class, () -> move(CourierStatus.PICKED_UP, 0, null, null));
        assertEquals(CourierStatus.PENDING, service.get("courier-a", 1).status());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM courier_status_history", Integer.class));
    }
}
