package io.store.catalog.product;

import java.math.BigDecimal;

/** What an admin may set on a product. {@code active} is optional: a new product defaults to active. */
public record ProductCommand(Long categoryId, String name, String description, BigDecimal price, int stockQuantity,
        String imageUrl, Boolean active) {
}
