package io.store.payment.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs {@link PaymentCompletionJob} on a timer. Switched off in tests (payment.completion.scheduler-enabled=false). */
@Component
@ConditionalOnProperty(name = "payment.completion.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class PaymentCompletionScheduler {

    private final PaymentCompletionJob job;

    PaymentCompletionScheduler(PaymentCompletionJob job) {
        this.job = job;
    }

    @Scheduled(fixedDelayString = "${payment.completion.poll-ms:1000}")
    void tick() {
        job.runOnce();
    }
}
