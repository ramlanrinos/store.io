package io.store.payment.payment;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import io.store.payment.webhook.PaymentEvent;
import io.store.payment.webhook.WebhookSender;

/**
 * One round of "finish the delayed payments that are due and tell Order". The scheduler calls it every second;
 * tests call it directly.
 */
@Component
public class PaymentCompletionJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentCompletionJob.class);

    private final PaymentRepository payments;
    private final PaymentCompleter completer;
    private final WebhookSender sender;
    private final CompletionProperties properties;

    PaymentCompletionJob(PaymentRepository payments, PaymentCompleter completer, WebhookSender sender,
            CompletionProperties properties) {
        this.payments = payments;
        this.completer = completer;
        this.sender = sender;
        this.properties = properties;
    }

    /** @return how many payments this run completed (and so how many events it sent) */
    public int runOnce() {
        List<Long> due = payments.findDueDelayedIds(properties.delaySeconds());
        int completed = 0;
        for (long id : due) {
            try {
                if (completer.complete(id)) {
                    Payment payment = payments.findById(id).orElseThrow();
                    sender.sendAsync(PaymentEvent.succeeded(id, payment.getOrderId(), Instant.now()));
                    completed++;
                }
            } catch (RuntimeException e) {
                // One bad payment must not stop the others. It is still PENDING, so the next run tries it again.
                log.error("Could not complete payment {}", id, e);
            }
        }
        return completed;
    }
}
