package swiftdrop.backend.tracking;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration
public class TrackingConfiguration {
    @Bean StatusHistoryService statusHistoryService(JdbcTemplate jdbc, Clock clock) {
        return new StatusHistoryService(jdbc, clock);
    }

    @Bean TrackingStore trackingStore(JdbcTemplate jdbc) { return new TrackingStore(jdbc); }

    @Bean TrackingQueryService trackingQueryService(TrackingStore store, StatusHistoryService history) {
        return new TrackingQueryService(store, history);
    }
}
