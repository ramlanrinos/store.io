package io.store.cart.cart;

import java.math.BigDecimal;
import java.util.List;

/** The cart as the customer sees it. The total and the unit count only include lines that are still available. */
public record CartView(List<CartLine> lines, BigDecimal total, int itemCount) {
}
