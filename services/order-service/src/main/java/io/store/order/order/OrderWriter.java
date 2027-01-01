package io.store.order.order;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import io.store.order.client.ReservedLine;

/**
 * The short database steps of checkout, payment and cancel. They are kept apart from {@link OrderService} on
 * purpose: the service calls other services over HTTP, and no database transaction may stay open during such a call.
 * Every status change first asks {@link OrderStatus} whether the move is allowed.
 */
@Component
class OrderWriter {

    private final OrderRepository orders;

    OrderWriter(OrderRepository orders) {
        this.orders = orders;
    }

    /**
     * Step 1 of checkout: the order exists as PENDING, so it has the id that the stock reservation needs. The unique
     * (customer, key) constraint refuses a second order for the same key: that is a DataIntegrityViolationException.
     */
    @Transactional
    Order createPending(UUID customerId, ShippingAddress address, String idempotencyKey, String requestHash) {
        return orders.save(Order.pending(customerId, address, idempotencyKey, requestHash));
    }

    /** Stores the snapshot lines and the total and sets PENDING_PAYMENT, all in one transaction. */
    @Transactional
    void reserve(long orderId, List<ReservedLine> lines) {
        Order order = orders.findById(orderId).orElseThrow(() -> new IllegalStateException("Order " + orderId + " disappeared."));
        order.reserve(lines);
    }

    /** PENDING to CANCELLED (checkout failed). Never touches an order that already moved on. */
    void cancelPending(long orderId) {
        OrderStatus.PENDING.requireMoveTo(OrderStatus.CANCELLED);
        orders.transition(orderId, OrderStatus.PENDING, OrderStatus.CANCELLED);
    }

    /** PENDING_PAYMENT to CANCELLED (customer cancel). False if the order moved on or an attempt is pending. */
    boolean cancelUnpaid(long orderId) {
        OrderStatus.PENDING_PAYMENT.requireMoveTo(OrderStatus.CANCELLED);
        return orders.cancelUnpaid(orderId) == 1;
    }

    /** PAID to REFUNDED. False if the order was not PAID any more. */
    boolean markRefunded(long orderId) {
        OrderStatus.PAID.requireMoveTo(OrderStatus.REFUNDED);
        return orders.transition(orderId, OrderStatus.PAID, OrderStatus.REFUNDED) == 1;
    }

    /** PENDING_PAYMENT to PAID. False if the order was not waiting for payment any more. */
    boolean markPaid(long orderId, long paymentId) {
        OrderStatus.PENDING_PAYMENT.requireMoveTo(OrderStatus.PAID);
        return orders.markPaid(orderId, paymentId) == 1;
    }

    boolean markDeclined(long orderId, int attempt) {
        return orders.markDeclined(orderId, attempt) == 1;
    }

    boolean markPaymentPending(long orderId, long paymentId) {
        return orders.markPaymentPending(orderId, paymentId) == 1;
    }

    /** PENDING_PAYMENT to FAILED once the attempts are used up. True if this call made the change. */
    boolean failWhenOutOfAttempts(long orderId, int maxAttempts) {
        OrderStatus.PENDING_PAYMENT.requireMoveTo(OrderStatus.FAILED);
        return orders.failWhenOutOfAttempts(orderId, maxAttempts) == 1;
    }

    /** PENDING_PAYMENT to FAILED because the customer did not pay in time. True if this call made the change. */
    boolean failTimedOut(long orderId) {
        OrderStatus.PENDING_PAYMENT.requireMoveTo(OrderStatus.FAILED);
        return orders.failTimedOut(orderId) == 1;
    }

    boolean eventSeen(String eventId) {
        return orders.eventCount(eventId) > 0;
    }

    void recordEvent(String eventId) {
        orders.recordEvent(eventId);
    }
}
