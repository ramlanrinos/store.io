package io.store.payment.web;

import java.math.BigDecimal;
import java.time.Instant;

import io.store.payment.payment.PaymentStatus;
import io.store.payment.payment.PaymentTransaction;
import io.store.payment.payment.TransactionType;

/** One line of a payment's history, as the API shows it. Amounts are LKR. */
public record TransactionResponse(long id, TransactionType type, BigDecimal amount, PaymentStatus outcome,
        Instant createdAt) {

    static TransactionResponse from(PaymentTransaction t) {
        return new TransactionResponse(t.getId(), t.getType(), t.getAmount(), t.getOutcome(), t.getCreatedAt());
    }
}
