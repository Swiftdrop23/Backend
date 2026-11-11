package swiftdrop.backend.deliveryrequest.persistence;

import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import swiftdrop.backend.parcel.event.ParcelCreatedEvent;
import swiftdrop.backend.shared.config.RabbitConfig;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Opt-in at-least-once dispatcher. Consumer deduplication is required before non-idempotent notifications. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "swiftdrop.delivery.outbox-enabled", havingValue = "true")
public class DeliveryOutboxPublisher {
    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transaction;

    public DeliveryOutboxPublisher(JdbcTemplate jdbc, RabbitTemplate rabbit, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.rabbit = rabbit; this.transaction = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelayString = "${swiftdrop.delivery.outbox-delay-ms:5000}")
    public void dispatch() {
        transaction.executeWithoutResult(status -> {
            var events = jdbc.query("""
                SELECT * FROM delivery_outbox WHERE published_at IS NULL ORDER BY attempts,created_at,id
                LIMIT 5 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Pending(rs.getObject("id", UUID.class), new ParcelCreatedEvent(
                    rs.getLong("parcel_id"), rs.getString("tracking_number"),
                    rs.getString("receiver_name"), rs.getString("receiver_address"))));
            for (Pending pending : events) {
                try {
                    var correlation = new CorrelationData(pending.id().toString());
                    rabbit.convertAndSend(RabbitConfig.EXCHANGE, RabbitConfig.PARCEL_CREATED_KEY, pending.event(), message -> {
                        message.getMessageProperties().setMessageId(pending.id().toString());
                        return message;
                    }, correlation);
                    if (!correlation.getFuture().get(5, TimeUnit.SECONDS).ack() || correlation.getReturned() != null) {
                        throw new IllegalStateException("Broker did not confirm routing");
                    }
                    jdbc.update("UPDATE delivery_outbox SET published_at=CURRENT_TIMESTAMP,attempts=attempts+1 WHERE id=?", pending.id());
                } catch (Exception ex) {
                    if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                    jdbc.update("UPDATE delivery_outbox SET attempts=attempts+1 WHERE id=?", pending.id());
                }
            }
        });
    }

    private record Pending(UUID id, ParcelCreatedEvent event) {}
}
