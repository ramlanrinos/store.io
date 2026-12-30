package io.store.payment.payment;

/** The demo scenario that decides how a payment ends (ADR-0009). There is no card data: the scenario is the input. */
public enum Scenario {
    /** The payment succeeds at once. */
    SUCCESS,
    /** The gateway declines at once. */
    DECLINED,
    /** The payment stays PENDING and finishes later (completion and the webhook come with issue #104). */
    DELAYED
}
