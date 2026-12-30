package io.store.payment.payment;

/** The order already has a live payment (pending or succeeded) under another key (ADR-0009): answered with 409. */
public class OrderAlreadyPaidException extends RuntimeException {

    public OrderAlreadyPaidException(long orderId) {
        super("Order " + orderId + " already has a pending or successful payment.");
    }
}
