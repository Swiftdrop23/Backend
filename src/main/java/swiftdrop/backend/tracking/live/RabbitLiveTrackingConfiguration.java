package swiftdrop.backend.tracking.live;

import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Off by default. Turn on with swiftdrop.tracking.live.rabbit-enabled=true once Member 9 publishes
 * ParcelStatusChanged to swiftdrop.events with routing key parcel.status.changed.
 * Each API instance gets its own temporary queue, so every instance can push to the browsers connected to it.
 */
@Configuration
@Profile("!worker")
@ConditionalOnProperty(name = "swiftdrop.tracking.live.rabbit-enabled", havingValue = "true")
public class RabbitLiveTrackingConfiguration {
    public static final String STATUS_CHANGED_KEY = "parcel.status.changed";

    @Bean Queue liveTrackingQueue() { return new AnonymousQueue(); }

    @Bean Binding liveTrackingBinding(Queue liveTrackingQueue, TopicExchange swiftdropExchange) {
        return BindingBuilder.bind(liveTrackingQueue).to(swiftdropExchange).with(STATUS_CHANGED_KEY);
    }

    @Bean RabbitStatusListener rabbitStatusListener(LiveTrackingHub hub) { return new RabbitStatusListener(hub); }

    public static class RabbitStatusListener {
        private final LiveTrackingHub hub;

        RabbitStatusListener(LiveTrackingHub hub) { this.hub = hub; }

        @RabbitListener(queues = "#{liveTrackingQueue.name}")
        public void onStatusChanged(ParcelStatusChanged event) {
            hub.publish(event.trackingNo());
        }
    }
}
