package swiftdrop.backend.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "swiftdrop.webhooks.worker-enabled", havingValue = "true")
public class WebhookWorker {
    private final WebhookService webhooks;

    public WebhookWorker(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @Scheduled(fixedDelayString = "${swiftdrop.webhooks.poll-delay:1000}")
    public void deliver() {
        webhooks.processNext();
    }
}
