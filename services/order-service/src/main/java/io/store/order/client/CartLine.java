package io.store.order.client;

/** One line of the customer's cart as Cart's internal API reports it: ids and quantity, no price. */
public record CartLine(long productId, int quantity) {
}
