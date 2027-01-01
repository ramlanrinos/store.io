package io.store.order.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One row of the admin order list. */
public record AdminOrderSummary(long id, UUID customerId, OrderStatus status, BigDecimal total, Instant createdAt) {

    static AdminOrderSummary from(Order order) {
        return new AdminOrderSummary(order.getId(), order.getCustomerId(), order.getStatus(), order.getTotal(),
                order.getCreatedAt());
    }
}
