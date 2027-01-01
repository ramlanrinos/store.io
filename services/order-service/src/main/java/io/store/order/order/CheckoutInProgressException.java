package io.store.order.order;

/** A checkout with this key is still running (or was cut off midway). Becomes a 409; the client retries later. */
public class CheckoutInProgressException extends RuntimeException {

    public CheckoutInProgressException() {
        super("A checkout with this Idempotency-Key is still in progress. Try again in a moment with the same key.");
    }
}
