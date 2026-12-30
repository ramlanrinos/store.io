package io.store.payment.web;

import java.math.BigDecimal;
import java.util.UUID;

import io.store.payment.payment.Payment;
import io.store.payment.payment.PaymentStatus;
import io.store.payment.payment.Scenario;

/** A payment as the API shows it. Amounts are LKR. */
public record PaymentResponse(long id, long orderId, UUID customerId, BigDecimal amount, String currency,
        Scenario scenario, PaymentStatus status) {

    static PaymentResponse from(Payment p) {
        return new PaymentResponse(p.getId(), p.getOrderId(), p.getCustomerId(), p.getAmount(), p.getCurrency(),
                p.getScenario(), p.getStatus());
    }
}
