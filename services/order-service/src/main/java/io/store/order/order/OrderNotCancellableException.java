package io.store.order.order;

/**
 * Only an unpaid order with no attempt running, or a PAID order, can be cancelled, and only once. Becomes a 409.
 */
public class OrderNotCancellableException extends RuntimeException {

    public OrderNotCancellableException(long id, OrderStatus status, boolean attemptPending) {
        super(attemptPending
                ? "Order " + id + " has a payment attempt in progress and cannot be cancelled yet."
                : "Order " + id + " is " + status + " and cannot be cancelled.");
    }
}
