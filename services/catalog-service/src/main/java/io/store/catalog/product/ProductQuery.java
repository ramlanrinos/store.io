package io.store.catalog.product;

import java.math.BigDecimal;
import java.util.List;

/**
 * The optional filters of the product list. A null field means "do not filter on this".
 * {@code ids} is for services such as Cart that need a few specific products (at most 50).
 */
public record ProductQuery(String text, Long categoryId, BigDecimal minPrice, BigDecimal maxPrice, List<Long> ids) {
}
