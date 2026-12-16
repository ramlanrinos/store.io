package io.store.catalog.stock;

/** One line of a reservation request: how many units of which product. */
public record StockItem(long productId, int quantity) {
}
