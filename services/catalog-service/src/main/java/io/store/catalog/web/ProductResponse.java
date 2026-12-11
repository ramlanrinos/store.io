package io.store.catalog.web;

import java.math.BigDecimal;

import io.store.catalog.product.Product;

/** What the public API shows. The active flag and the timestamps stay internal. */
public record ProductResponse(Long id, Long categoryId, String categoryName, String name, String description,
        BigDecimal price, int stockQuantity, String imageUrl) {

    static ProductResponse from(Product product) {
        return new ProductResponse(product.getId(), product.getCategory().getId(), product.getCategory().getName(),
                product.getName(), product.getDescription(), product.getPrice(), product.getStockQuantity(),
                product.getImageUrl());
    }
}
