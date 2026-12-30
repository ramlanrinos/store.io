package io.store.order.order;

/** Only an order that waits for payment, with no attempt still running, can be paid. Becomes a 409. */
public class OrderNotPayableException extends RuntimeException {

    public OrderNotPayableException(long id, OrderStatus status, boolean attemptPending) {
        super(attemptPending
                ? "Order " + id + " already has a payment attempt in progress."
                : "Order " + id + " is " + status + " and cannot be paid.");
    }
}
