package io.store.order.order;

import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs {@link PaymentTimeoutJob} on a timer. Switched off in tests (order.timeout.scheduler-enabled=false).
 * There is one Order instance; if there were several, the conditional updates would still keep a double run safe.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "order.timeout.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class PaymentTimeoutScheduler {

    private final PaymentTimeoutJob job;

    PaymentTimeoutScheduler(PaymentTimeoutJob job) {
        this.job = job;
    }

    @Scheduled(fixedDelayString = "${order.timeout.poll-seconds:30}", timeUnit = TimeUnit.SECONDS)
    void tick() {
        job.runOnce();
    }
}
