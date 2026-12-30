package io.store.order.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.store.order.order.OrderStatus;
import io.store.order.order.OrderView;
import io.store.order.order.ShippingAddress;

/**
 * A whole order: status, total (LKR), delivery address and the lines with their price snapshot. While it waits for
 * payment, failedAttempts and paymentPending tell the page how many tries are used and whether one is still running.
 * paymentId is the live payment (pending, paid or refunded), or null; the page uses it to load the transactions.
 */
public record OrderResponse(long id, OrderStatus status, BigDecimal total, Shipping shipping, List<Item> items,
        int failedAttempts, boolean paymentPending, Long paymentId, Instant createdAt) {

    public record Shipping(String name, String line1, String line2, String city, String phone) {

        static Shipping from(ShippingAddress a) {
            return new Shipping(a.name(), a.line1(), a.line2(), a.city(), a.phone());
        }
    }

    public record Item(long productId, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {
    }

    static OrderResponse from(OrderView view) {
        return new OrderResponse(view.id(), view.status(), view.total(), Shipping.from(view.shipping()),
                view.items().stream()
                        .map(i -> new Item(i.productId(), i.productName(), i.unitPrice(), i.quantity(), i.lineTotal()))
                        .toList(),
                view.failedAttempts(), view.paymentPending(), view.paymentId(), view.createdAt());
    }
}
