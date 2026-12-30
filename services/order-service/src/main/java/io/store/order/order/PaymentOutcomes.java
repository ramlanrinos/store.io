package io.store.order.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import io.store.order.client.PaymentClient;
import io.store.order.client.PaymentProperties;
import io.store.order.client.StockClient;

/**
 * The one place that applies what Payment tells us (ADR-0009). The answer to the pay call and the webhook both
 * come here, so both paths behave the same, and every method is safe to run twice for the same outcome: each
 * database step is a conditional update that changes the order only once.
 */
@Component
class PaymentOutcomes {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutcomes.class);

    private final OrderRepository orders;
    private final OrderWriter writer;
    private final PaymentClient payments;
    private final StockClient stock;
    private final int maxAttempts;

    PaymentOutcomes(OrderRepository orders, OrderWriter writer, PaymentClient payments, StockClient stock,
            PaymentProperties properties) {
        this.orders = orders;
        this.writer = writer;
        this.payments = payments;
        this.stock = stock;
        this.maxAttempts = properties.maxAttempts();
    }

    /**
     * The payment succeeded. PENDING_PAYMENT becomes PAID. If the order cannot take the money any more (it was
     * cancelled or failed while the payment was running), the money is given back at once. A repeat for the
     * payment that already paid the order does nothing.
     */
    void succeeded(long orderId, long paymentId) {
        if (writer.markPaid(orderId, paymentId)) {
            return;
        }
        Order order = orders.findById(orderId).orElse(null);
        if (order == null) {
            log.warn("Payment {} succeeded for unknown order {}; ignored.", paymentId, orderId);
            return;
        }
        if (order.getStatus() == OrderStatus.PAID && Long.valueOf(paymentId).equals(order.getPaymentId())) {
            return; // the same outcome again
        }
        log.warn("Payment {} succeeded but order {} is {}; refunding.", paymentId, orderId, order.getStatus());
        payments.refund(paymentId);
    }

    /**
     * Attempt number {@code attempt} was declined. It is counted once; when the attempts are used up the order
     * becomes FAILED and its stock goes back to Catalog (best effort, like a failed checkout).
     */
    void declined(long orderId, int attempt) {
        writer.markDeclined(orderId, attempt);
        if (writer.failWhenOutOfAttempts(orderId, maxAttempts)) {
            releaseQuietly(orderId);
        }
    }

    /** Gives the order's stock back, best effort: a failure is logged and the stock waits for the clean-up (M7). */
    void releaseQuietly(long orderId) {
        try {
            stock.release(orderId);
        } catch (RuntimeException e) {
            log.warn("Could not release the stock of failed order {}; it stays reserved until clean-up: {}",
                    orderId, e.getMessage());
        }
    }

    /** The attempt was accepted but has not finished: remember it, so the customer cannot start a second one. */
    void pending(long orderId, long paymentId) {
        writer.markPaymentPending(orderId, paymentId);
    }
}
