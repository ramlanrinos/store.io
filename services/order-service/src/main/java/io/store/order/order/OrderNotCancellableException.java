package io.store.order.order;

/** Only a CONFIRMED order can be cancelled, and only once. Becomes a 409. */
public class OrderNotCancellableException extends RuntimeException {

    public OrderNotCancellableException(long id, OrderStatus status) {
        super("Order " + id + " is " + status + " and cannot be cancelled.");
    }
}
