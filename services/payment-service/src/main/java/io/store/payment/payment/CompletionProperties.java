package io.store.payment.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How DELAYED payments finish. {@code delaySeconds} comes from PAYMENT_DELAY_SECONDS (ADR-0009, default 5).
 * {@code schedulerEnabled} exists so that tests can switch the background job off and run it by hand.
 */
@ConfigurationProperties(prefix = "payment.completion")
public record CompletionProperties(
        @DefaultValue("5") int delaySeconds,
        @DefaultValue("1000") long pollMs,
        @DefaultValue("true") boolean schedulerEnabled) {

    public CompletionProperties {
        if (delaySeconds < 0) {
            throw new IllegalStateException("PAYMENT_DELAY_SECONDS must not be negative.");
        }
    }
}
