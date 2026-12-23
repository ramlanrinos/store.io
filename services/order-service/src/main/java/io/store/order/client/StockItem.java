package io.store.order.client;

/** What Order asks Catalog to reserve: this product, this many units. */
public record StockItem(long productId, int quantity) {
}
