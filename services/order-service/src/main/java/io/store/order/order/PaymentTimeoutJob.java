package io.store.order.order;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import io.store.order.client.PaymentClient;
import io.store.order.client.PaymentResult;

/**
 * Gives up on unpaid orders (ADR-0009), so an order does not hold stock forever. An order that is still
 * PENDING_PAYMENT after {@code order.timeout.minutes} becomes FAILED and its stock goes back to Catalog.
 *
 * <p>If an attempt is pending, Payment is asked first: a payment that succeeded in the meantime makes the order
 * PAID, never FAILED. If Payment cannot be reached the order is left for the next run. The status change is one
 * conditional update, so running the job twice, or at the same moment as a payment, is safe: whoever changes the
 * order first wins, and a payment that arrives after the job won is refunded by the late-payment rule.
 */
@Component
@EnableConfigurationProperties(OrderTimeoutProperties.class)
public class PaymentTimeoutJob {

    static final int BATCH = 50;

    private static final Logger log = LoggerFactory.getLogger(PaymentTimeoutJob.class);

    private final OrderRepository orders;
    private final OrderWriter writer;
    private final PaymentOutcomes outcomes;
    private final PaymentClient payments;
    private final Duration timeout;

    PaymentTimeoutJob(OrderRepository orders, OrderWriter writer, PaymentOutcomes outcomes, PaymentClient payments,
            OrderTimeoutProperties properties) {
        this.orders = orders;
        this.writer = writer;
        this.outcomes = outcomes;
        this.payments = payments;
        this.timeout = Duration.ofMinutes(properties.minutes());
    }

    /** One pass over the oldest timed-out orders. Returns how many orders this pass made FAILED. */
    public int runOnce() {
        List<Long> due = orders.findTimedOutIds(Instant.now().minus(timeout), PageRequest.of(0, BATCH));
        int failed = 0;
        for (long id : due) {
            try {
                if (timeOut(id)) {
                    failed++;
                }
            } catch (RuntimeException e) {
                // One order that cannot be handled now (for example Payment is down) must not stop the others.
                log.warn("Could not time out order {}; it is tried again on the next run: {}", id, e.getMessage());
            }
        }
        return failed;
    }

    private boolean timeOut(long id) {
        Order order = orders.findById(id).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            return false; // it moved on after the list was read
        }
        if (order.isPaymentPending() && order.getPaymentId() != null) {
            PaymentResult result = payments.get(order.getPaymentId()); // throws if Payment is down: skip for now
            if (result.status() == PaymentResult.Status.SUCCEEDED) {
                outcomes.succeeded(id, order.getPaymentId()); // paid in the meantime: not a timeout
                return false;
            }
        }
        if (!writer.failTimedOut(id)) {
            return false; // paid, cancelled or failed at this very moment
        }
        log.info("Order {} was not paid in time; it is FAILED and its stock goes back.", id);
        outcomes.releaseQuietly(id);
        return true;
    }
}
