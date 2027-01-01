package io.store.order.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * The numbers for the admin dashboard (ADR-0010). Revenue is money in LKR that Order stored itself:
 * {@code gross} is everything that was paid, {@code refunded} what was given back, {@code net} the difference.
 */
public record OrderSummaryView(OrderPeriod period, Instant from, Instant generatedAt, long totalOrders,
        Map<OrderStatus, Long> ordersByStatus, Revenue revenue) {

    public record Revenue(String currency, BigDecimal gross, BigDecimal refunded, BigDecimal net) {
    }
}
