package swiftdrop.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Disabled;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@Disabled("Use DeliveryDatabaseIntegrationTests and the marked local PostgreSQL runner; never inherit a live datasource")
class BackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
