package io.store.cart.web;

import java.math.BigDecimal;
import java.util.List;

import io.store.cart.cart.CartLine;
import io.store.cart.cart.CartView;

/**
 * The cart with names, prices and totals (LKR). A line with {@code available=false} is a product Catalog no longer
 * sells; it has no name or price and is not part of the total. {@code stockQuantity} lets the page warn when the
 * quantity is more than what is left.
 */
public record CartResponse(List<Line> items, BigDecimal total, int itemCount) {

    public record Line(long productId, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal,
            Integer stockQuantity, String imageUrl, boolean available) {

        static Line from(CartLine line) {
            return new Line(line.productId(), line.name(), line.unitPrice(), line.quantity(), line.lineTotal(),
                    line.stockQuantity(), line.imageUrl(), line.available());
        }
    }

    static CartResponse from(CartView view) {
        return new CartResponse(view.lines().stream().map(Line::from).toList(), view.total(), view.itemCount());
    }
}
