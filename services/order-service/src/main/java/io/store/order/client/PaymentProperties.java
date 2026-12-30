package io.store.order.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where Payment is, the secret that signs its webhooks (ADR-0009) and how many declined attempts an order gets.
 * No default URL or secret: the service refuses to start without PAYMENT_URL and PAYMENT_WEBHOOK_SECRET.
 */
@ConfigurationProperties(prefix = "payment")
public record PaymentProperties(String url, Duration connectTimeout, Duration readTimeout, String webhookSecret,
        Integer maxAttempts) {

    static final int MIN_SECRET_LENGTH = 16;

    public PaymentProperties {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("PAYMENT_URL is not set (for example http://payment-service:8080).");
        }
        if (webhookSecret == null || webhookSecret.trim().length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "PAYMENT_WEBHOOK_SECRET must be set to a secret of at least " + MIN_SECRET_LENGTH + " characters.");
        }
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
        maxAttempts = maxAttempts == null ? 3 : maxAttempts;
        if (maxAttempts < 1) {
            throw new IllegalStateException("PAYMENT_MAX_ATTEMPTS must be at least 1.");
        }
    }
}
