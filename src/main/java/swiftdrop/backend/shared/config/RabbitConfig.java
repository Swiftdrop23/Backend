package swiftdrop.backend.shared.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "swiftdrop.events";
    public static final String PARCEL_CREATED_QUEUE = "parcel.created.queue";
    public static final String PARCEL_CREATED_KEY = "parcel.created";

    @Bean
    public TopicExchange swiftdropExchange() {
        return new TopicExchange(EXCHANGE);
    }

    @Bean
    public Queue parcelCreatedQueue() {
        return QueueBuilder.durable(PARCEL_CREATED_QUEUE).build();
    }

    @Bean
    public Binding parcelCreatedBinding(Queue parcelCreatedQueue, TopicExchange swiftdropExchange) {
        return BindingBuilder.bind(parcelCreatedQueue)
                .to(swiftdropExchange)
                .with(PARCEL_CREATED_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}