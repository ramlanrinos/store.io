package io.store.payment.payment;

/** The same Idempotency-Key arrived with a different request (ADR-0009): a client bug, answered with 422. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException() {
        super("This Idempotency-Key was already used for a different payment request.");
    }
}
