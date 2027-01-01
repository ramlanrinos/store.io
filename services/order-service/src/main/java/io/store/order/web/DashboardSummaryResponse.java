package io.store.order.web;

import java.time.Instant;
import java.util.Map;

import io.store.order.order.OrderPeriod;
import io.store.order.order.OrderStatus;
import io.store.order.order.OrderSummaryView;

/** The admin dashboard numbers: orders per status and revenue (LKR) for a period. {@code from} is null for all time. */
public record DashboardSummaryResponse(OrderPeriod period, Instant from, Instant generatedAt, long totalOrders,
        Map<OrderStatus, Long> ordersByStatus, OrderSummaryView.Revenue revenue) {

    public static DashboardSummaryResponse from(OrderSummaryView v) {
        return new DashboardSummaryResponse(v.period(), v.from(), v.generatedAt(), v.totalOrders(), v.ordersByStatus(),
                v.revenue());
    }
}
