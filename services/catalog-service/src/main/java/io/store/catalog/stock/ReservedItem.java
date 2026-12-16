package io.store.catalog.stock;

import java.math.BigDecimal;

/** One reserved line, with the name and price Catalog had when the stock was taken (the order's price snapshot). */
public record ReservedItem(long productId, String name, BigDecimal unitPrice, int quantity) {
}
