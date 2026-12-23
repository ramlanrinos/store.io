package io.store.cart.cart;

import java.math.BigDecimal;

/**
 * One line of the cart view. For a product Catalog no longer sells, {@code available} is false and the name,
 * prices and stock are null. {@code lineTotal} is unit price times quantity, computed here with BigDecimal.
 */
public record CartLine(long productId, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal,
        Integer stockQuantity, String imageUrl, boolean available) {
}
