package io.store.payment.payment;

/** A payment and whether this call created it ({@code created}) or returned the one from an earlier identical call. */
public record PaymentResult(Payment payment, boolean created) {
}
