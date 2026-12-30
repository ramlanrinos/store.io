package io.store.order.order;

/** The demo outcome the customer picks (ADR-0009). There is no card data anywhere; this is the only input. */
public enum PaymentScenario {
    /** The payment succeeds at once. */
    SUCCESS,
    /** The gateway declines at once. */
    DECLINED,
    /** The payment stays pending for a few seconds, then succeeds and Payment sends a webhook. */
    DELAYED
}
