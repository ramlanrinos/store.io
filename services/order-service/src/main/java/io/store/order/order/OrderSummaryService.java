package io.store.order.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin dashboard numbers from Order's own database (ADR-0010). One aggregate query groups the orders by status
 * (counts and sums are computed by MySQL; at most one row per status comes back), and the money is added up here
 * with BigDecimal.
 *
 * Revenue rule: an order that was paid and still stands (PAID, PROCESSING, SHIPPED, DELIVERED) is net revenue, an
 * order that was paid and given back (REFUNDED) is refunded, and every other status never produced money.
 */
@Service
public class OrderSummaryService {

    static final String CURRENCY = "LKR";
    private static final Set<OrderStatus> PAID_AND_KEPT = EnumSet.of(OrderStatus.PAID, OrderStatus.PROCESSING,
            OrderStatus.SHIPPED, OrderStatus.DELIVERED);

    private final OrderRepository orders;
    private final Clock clock;

    public OrderSummaryService(OrderRepository orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public OrderSummaryView summary(OrderPeriod period) {
        Instant from = period.from(clock);
        List<StatusTotal> rows = from == null ? orders.totalsByStatus() : orders.totalsByStatusSince(from);

        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        for (OrderStatus status : OrderStatus.values()) {
            counts.put(status, 0L); // every status is present, so the dashboard never has to guess
        }
        BigDecimal kept = BigDecimal.ZERO.setScale(2);
        BigDecimal refunded = BigDecimal.ZERO.setScale(2);
        long total = 0;
        for (StatusTotal row : rows) {
            counts.put(row.getStatus(), row.getOrders());
            total += row.getOrders();
            BigDecimal sum = row.getTotal() == null ? BigDecimal.ZERO : row.getTotal();
            if (PAID_AND_KEPT.contains(row.getStatus())) {
                kept = kept.add(sum);
            } else if (row.getStatus() == OrderStatus.REFUNDED) {
                refunded = refunded.add(sum);
            }
        }
        var revenue = new OrderSummaryView.Revenue(CURRENCY, kept.add(refunded), refunded, kept);
        return new OrderSummaryView(period, from, Instant.now(clock), total, counts, revenue);
    }
}
