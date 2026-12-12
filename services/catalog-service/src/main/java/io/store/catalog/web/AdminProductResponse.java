package io.store.catalog.web;

import java.math.BigDecimal;

import io.store.catalog.product.Product;

/** What the admin API shows: the public fields plus the active flag. */
public record AdminProductResponse(Long id, Long categoryId, String categoryName, String name, String description,
        BigDecimal price, int stockQuantity, String imageUrl, boolean active) {

    static AdminProductResponse from(Product product) {
        return new AdminProductResponse(product.getId(), product.getCategory().getId(),
                product.getCategory().getName(), product.getName(), product.getDescription(), product.getPrice(),
                product.getStockQuantity(), product.getImageUrl(), product.isActive());
    }
}
