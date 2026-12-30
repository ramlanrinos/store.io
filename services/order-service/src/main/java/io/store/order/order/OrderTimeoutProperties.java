package io.store.order.order;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How long an unpaid order may wait (ADR-0009) and how often the timeout job looks. The job can be switched off
 * (the tests do), because the order of events in a test is easier to control when nothing runs by itself.
 */
@ConfigurationProperties(prefix = "order.timeout")
public record OrderTimeoutProperties(Integer minutes, Integer pollSeconds, Boolean schedulerEnabled) {

    public OrderTimeoutProperties {
        minutes = minutes == null ? 15 : minutes;
        pollSeconds = pollSeconds == null ? 30 : pollSeconds;
        schedulerEnabled = schedulerEnabled == null || schedulerEnabled;
        if (minutes < 1) {
            throw new IllegalStateException("PAYMENT_TIMEOUT_MINUTES must be at least 1.");
        }
        if (pollSeconds < 1) {
            throw new IllegalStateException("ORDER_TIMEOUT_POLL_SECONDS must be at least 1.");
        }
    }
}
