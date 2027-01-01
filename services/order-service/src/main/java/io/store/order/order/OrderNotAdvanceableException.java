package io.store.order.order;

/** The order cannot make this fulfilment move now: wrong status, or a refund is in progress. Becomes a 409. */
public class OrderNotAdvanceableException extends RuntimeException {

    public OrderNotAdvanceableException(long id, OrderStatus current, OrderStatus wanted, boolean refundInProgress) {
        super(refundInProgress
                ? "Order " + id + " has a refund in progress and cannot move forward."
                : "Order " + id + " is " + current + " and cannot move to " + wanted + ".");
    }
}
