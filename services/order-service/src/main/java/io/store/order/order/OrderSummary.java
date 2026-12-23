package io.store.order.order;

import java.math.BigDecimal;
import java.time.Instant;

/** One row of "my orders". */
public record OrderSummary(long id, OrderStatus status, BigDecimal total, Instant createdAt) {

    static OrderSummary from(Order order) {
        return new OrderSummary(order.getId(), order.getStatus(), order.getTotal(), order.getCreatedAt());
    }
}
