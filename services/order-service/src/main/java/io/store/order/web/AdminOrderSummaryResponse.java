package io.store.order.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import io.store.order.order.AdminOrderSummary;
import io.store.order.order.OrderStatus;

/** One row of the admin order list. */
public record AdminOrderSummaryResponse(long id, UUID customerId, OrderStatus status, BigDecimal total,
        Instant createdAt) {

    static AdminOrderSummaryResponse from(AdminOrderSummary s) {
        return new AdminOrderSummaryResponse(s.id(), s.customerId(), s.status(), s.total(), s.createdAt());
    }
}
