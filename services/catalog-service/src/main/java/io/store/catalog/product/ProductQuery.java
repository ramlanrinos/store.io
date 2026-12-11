package io.store.catalog.product;

import java.math.BigDecimal;

/** The optional filters of the product list. A null field means "do not filter on this". */
public record ProductQuery(String text, Long categoryId, BigDecimal minPrice, BigDecimal maxPrice) {
}
