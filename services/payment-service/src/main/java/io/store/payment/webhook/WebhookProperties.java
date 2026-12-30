package io.store.payment.webhook;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the webhook Payment sends to Order (ADR-0009). The secret comes from the environment
 * (PAYMENT_WEBHOOK_SECRET), never from Git, and there is no default: the service refuses to start without it.
 *
 * @param secret        shared with Order; signs every webhook
 * @param orderUrl      base URL of the Order service inside the Docker network (ORDER_SERVICE_URL)
 * @param connectTimeout how long to wait for a connection
 * @param readTimeout    how long to wait for Order's answer
 * @param retryDelays    the waits between attempts: three waits means four attempts in total
 */
@ConfigurationProperties(prefix = "payment.webhook")
public record WebhookProperties(
        String secret,
        String orderUrl,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout,
        @DefaultValue({"1s", "2s", "4s"}) List<Duration> retryDelays) {

    static final int MIN_SECRET_LENGTH = 16;

    public WebhookProperties {
        if (secret == null || secret.trim().length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "PAYMENT_WEBHOOK_SECRET must be set to a secret of at least " + MIN_SECRET_LENGTH + " characters.");
        }
        if (orderUrl == null || orderUrl.isBlank()) {
            throw new IllegalStateException("ORDER_SERVICE_URL must be set (for example http://order-service:8080).");
        }
    }
}
