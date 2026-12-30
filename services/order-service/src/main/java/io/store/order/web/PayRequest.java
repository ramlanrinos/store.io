package io.store.order.web;

import io.store.order.order.PaymentScenario;
import jakarta.validation.constraints.NotNull;

/** Body of the pay call. There is deliberately no card field: the demo scenario is the only input (ADR-0009). */
public record PayRequest(@NotNull PaymentScenario scenario) {
}
