package swiftdrop.backend.tracking;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import swiftdrop.backend.tracking.api.TrackingRateLimitFilter;
import swiftdrop.backend.tracking.live.LiveTrackingHub;
import swiftdrop.backend.tracking.live.LiveTrackingListeners;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;

@Configuration
public class TrackingConfiguration {
    @Bean StatusHistoryService statusHistoryService(JdbcTemplate jdbc, Clock clock, ApplicationEventPublisher events) {
        return new StatusHistoryService(jdbc, clock, events);
    }

    @Bean TrackingStore trackingStore(JdbcTemplate jdbc) { return new TrackingStore(jdbc); }

    @Bean TrackingQueryService trackingQueryService(TrackingStore store, StatusHistoryService history) {
        return new TrackingQueryService(store, history);
    }

    @Bean ReceiptPdfRenderer receiptPdfRenderer(Clock clock,
                                                @Value("${swiftdrop.tracking.receipt-zone:Asia/Colombo}") String zone) {
        return new ReceiptPdfRenderer(clock, ZoneId.of(zone));
    }

    @Bean(destroyMethod = "close") @Profile("!worker")
    LiveTrackingHub liveTrackingHub(TrackingQueryService tracking,
                                    @Value("${swiftdrop.tracking.live.timeout:PT30M}") Duration timeout,
                                    @Value("${swiftdrop.tracking.live.heartbeat:PT25S}") Duration heartbeat,
                                    @Value("${swiftdrop.tracking.live.max-connections:2000}") int maxConnections,
                                    @Value("${swiftdrop.tracking.live.max-per-parcel:20}") int maxPerParcel) {
        return new LiveTrackingHub(tracking, timeout, heartbeat, maxConnections, maxPerParcel);
    }

    @Bean @Profile("!worker")
    LiveTrackingListeners liveTrackingListeners(LiveTrackingHub hub) { return new LiveTrackingListeners(hub); }

    /** Limits per client address. Defaults: 30 lookups/minute, 10 live stream opens/minute. */
    @Bean @Profile("!worker")
    FilterRegistrationBean<TrackingRateLimitFilter> trackingRateLimitFilter(
            @Value("${swiftdrop.tracking.rate-limit.public-per-minute:30}") long publicPerMinute,
            @Value("${swiftdrop.tracking.rate-limit.live-per-minute:10}") long livePerMinute,
            @Value("${swiftdrop.tracking.rate-limit.trust-forwarded-for:false}") boolean trustForwardedFor,
            @Value("${swiftdrop.tracking.rate-limit.max-clients:10000}") int maxClients) {
        var filter = new TrackingRateLimitFilter(new TrackingRateLimitFilter.Limit(publicPerMinute, Duration.ofMinutes(1)),
                new TrackingRateLimitFilter.Limit(livePerMinute, Duration.ofMinutes(1)), trustForwardedFor, maxClients);
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/v1/tracking/public/*", "/api/v1/tracking/live/*");
        registration.setName("trackingRateLimitFilter");
        return registration;
    }
}
