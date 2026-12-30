package io.store.order.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A whole order with its snapshot lines, copied out of the entity inside the transaction. */
public record OrderView(long id, OrderStatus status, BigDecimal total, ShippingAddress shipping,
        List<Line> items, int failedAttempts, boolean paymentPending, Long paymentId, Instant createdAt) {

    public record Line(long productId, String productName, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {
    }

    static OrderView from(Order order) {
        List<Line> lines = order.getItems().stream()
                .map(i -> new Line(i.getProductId(), i.getProductName(), i.getUnitPrice(), i.getQuantity(),
                        i.lineTotal()))
                .toList();
        return new OrderView(order.getId(), order.getStatus(), order.getTotal(), order.shippingAddress(), lines,
                order.getFailedAttempts(), order.isPaymentPending(), order.getPaymentId(), order.getCreatedAt());
    }
}
