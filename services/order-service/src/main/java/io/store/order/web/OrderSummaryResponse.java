package io.store.order.web;

import java.math.BigDecimal;
import java.time.Instant;

import io.store.order.order.OrderStatus;
import io.store.order.order.OrderSummary;

/** One row of the order history. */
public record OrderSummaryResponse(long id, OrderStatus status, BigDecimal total, Instant createdAt) {

    static OrderSummaryResponse from(OrderSummary summary) {
        return new OrderSummaryResponse(summary.id(), summary.status(), summary.total(), summary.createdAt());
    }
}
