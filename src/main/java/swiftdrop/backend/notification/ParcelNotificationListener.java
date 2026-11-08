package swiftdrop.backend.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import swiftdrop.backend.parcel.event.ParcelCreatedEvent;
import swiftdrop.backend.shared.config.RabbitConfig;

@Slf4j
@Component
@Profile("worker")
public class ParcelNotificationListener {

    @RabbitListener(queues = RabbitConfig.PARCEL_CREATED_QUEUE)
    public void handleParcelCreated(ParcelCreatedEvent event) {
        // Async work: later email/SMS notifications can be sent from here
        log.info("Sending notification for parcel {} to {} ({})",
                event.trackingNumber(), event.receiverName(), event.receiverAddress());
    }
}