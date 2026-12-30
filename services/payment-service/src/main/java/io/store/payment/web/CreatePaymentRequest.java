package io.store.payment.web;

import java.math.BigDecimal;
import java.util.UUID;

import io.store.payment.payment.NewPayment;
import io.store.payment.payment.Scenario;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Body of POST /api/v1/internal/payments (Order only). There is deliberately no card field: the demo scenario is
 * the input (ADR-0009). The amount comes from Order's own stored total.
 */
public record CreatePaymentRequest(
        @NotNull @Positive Long orderId,
        @NotNull UUID customerId,
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @NotNull Scenario scenario) {

    NewPayment toNewPayment() {
        return new NewPayment(orderId, customerId, amount, scenario);
    }
}
