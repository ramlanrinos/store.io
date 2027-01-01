package io.store.order.order;

/** The checkout with this key already failed (stock was short or a service was down). Becomes a 409. */
public class CheckoutFailedException extends RuntimeException {

    public CheckoutFailedException() {
        super("The checkout with this Idempotency-Key already failed. Start again with a new Idempotency-Key.");
    }
}
