package io.store.order.order;

/** No such order for this customer. Another customer's order looks the same, so ids cannot be probed. */
public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(long id) {
        super("Order " + id + " was not found.");
    }
}
