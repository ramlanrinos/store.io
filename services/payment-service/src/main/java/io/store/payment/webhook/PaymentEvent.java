package io.store.payment.webhook;

import java.time.Instant;

/**
 * What Order is told: this payment ended like this. The {@code eventId} is built from the payment id and the type, so
 * it is the same on every retry (even after a restart) and Order can store it once and ignore repeats.
 */
public record PaymentEvent(String eventId, long paymentId, long orderId, String type, Instant occurredAt) {

    public static final String SUCCEEDED = "PAYMENT_SUCCEEDED";

    public static PaymentEvent succeeded(long paymentId, long orderId, Instant occurredAt) {
        return new PaymentEvent("pay-" + paymentId + "-" + SUCCEEDED, paymentId, orderId, SUCCEEDED, occurredAt);
    }
}
