package io.store.order.order;

/** The same Idempotency-Key arrived with a different checkout request (ADR-0009): a client bug, answered with 422. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException() {
        super("This Idempotency-Key was already used for a different checkout request.");
    }
}
