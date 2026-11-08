package swiftdrop.backend.parcel.event;

import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import swiftdrop.backend.shared.config.RabbitConfig;

@Component
@Profile("!worker")
@RequiredArgsConstructor
public class ParcelEventPublisher {

    private final RabbitTemplate rabbitTemplate;

    public void publishParcelCreated(ParcelCreatedEvent event) {
        rabbitTemplate.convertAndSend(
                RabbitConfig.EXCHANGE,
                RabbitConfig.PARCEL_CREATED_KEY,
                event
        );
    }
}