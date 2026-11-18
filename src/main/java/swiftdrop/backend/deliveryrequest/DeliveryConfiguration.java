package swiftdrop.backend.deliveryrequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import swiftdrop.backend.deliveryrequest.api.DeliveryAccess;
import swiftdrop.backend.deliveryrequest.persistence.JdbcDeliveryRepository;
import swiftdrop.backend.deliveryrequest.persistence.JdbcConfirmedDeliveryStore;
import swiftdrop.backend.deliveryrequest.persistence.JdbcDeliveryCancellationStore;
import swiftdrop.backend.notification.CustomerNotificationWriter;
import swiftdrop.backend.parcel.ConfirmedParcelCreation;
import swiftdrop.backend.parcel.CustomerSenderProfile;
import java.time.Clock;
import java.util.Optional;

@Configuration
public class DeliveryConfiguration {
    @Bean @ConditionalOnMissingBean(CustomerIdentityProvider.class)
    CustomerIdentityProvider unavailableIdentity() { return CustomerIdentityProvider.Unavailable::new; }

    @Bean @ConditionalOnMissingBean(CustomerSenderProfile.class)
    CustomerSenderProfile unavailableSenderProfile() { return customer -> Optional.empty(); }

    @Bean @ConditionalOnMissingBean(DeliveryPricingConfigurationProvider.class)
    DeliveryPricingConfigurationProvider adminPricingConfiguration(JdbcTemplate jdbc) {
        return new JdbcDeliveryPricingConfigurationProvider(jdbc);
    }

    @Bean @ConditionalOnMissingBean(Clock.class)
    Clock deliveryClock() { return Clock.systemUTC(); }

    @Bean ConfiguredDeliveryPricing configuredDeliveryPricing(DeliveryPricingConfigurationProvider provider) {
        return new ConfiguredDeliveryPricing(provider);
    }

    @Bean JdbcDeliveryRepository deliveryRepository(JdbcTemplate jdbc, CustomerNotificationWriter notifications) {
        return new JdbcDeliveryRepository(jdbc, notifications);
    }

    @Bean JdbcConfirmedDeliveryStore confirmationStore(JdbcDeliveryRepository repository, PlatformTransactionManager manager,
                                                       Clock clock) {
        return new JdbcConfirmedDeliveryStore(repository, new TransactionTemplate(manager), clock);
    }

    @Bean QuoteConfirmationService quoteConfirmationService(JdbcDeliveryRepository repository, ConfiguredDeliveryPricing pricing) {
        return new QuoteConfirmationService(repository, pricing);
    }

    @Bean
    @org.springframework.context.annotation.Profile("!worker")
    ConfirmedDeliveryService confirmedDeliveryService(CustomerIdentityProvider identity, QuoteConfirmationService confirmation,
                                                      JdbcConfirmedDeliveryStore store, ConfirmedParcelCreation parcels) {
        return new ConfirmedDeliveryService(identity, confirmation, store, parcels);
    }

    @Bean DeliveryAccess deliveryAccess(CustomerIdentityProvider identity,
                                       @Value("${swiftdrop.delivery.persistence-enabled:false}") boolean enabled) {
        return new DeliveryAccess(identity, enabled);
    }

    @Bean JdbcDeliveryCancellationStore cancellationStore(JdbcTemplate jdbc, PlatformTransactionManager manager,
                                                           CustomerNotificationWriter notifications) {
        return new JdbcDeliveryCancellationStore(jdbc, new TransactionTemplate(manager), notifications);
    }

    @Bean @org.springframework.context.annotation.Profile("!worker")
    DeliveryCancellationService cancellationService(CustomerIdentityProvider identity, JdbcDeliveryCancellationStore store) {
        return new DeliveryCancellationService(identity, store);
    }
}
