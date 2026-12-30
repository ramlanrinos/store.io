package io.store.order.client;

/** Payment refused the request as it stands (the order already has a live payment, or the key was reused). Becomes a 409. */
public class PaymentRejectedException extends RuntimeException {

    public PaymentRejectedException(String message) {
        super(message);
    }
}
