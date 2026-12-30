package io.store.payment.payment;

import java.math.BigDecimal;
import java.util.UUID;

/** What Order asks for: charge this customer this amount for this order, with this demo scenario. */
public record NewPayment(long orderId, UUID customerId, BigDecimal amount, Scenario scenario) {
}
