package io.store.order.client;

import java.math.BigDecimal;

/** One reserved line from Catalog: the name and price at the moment the stock was taken (the price snapshot). */
public record ReservedLine(long productId, String name, BigDecimal unitPrice, int quantity) {
}
