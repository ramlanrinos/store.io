package io.store.order.client;

/** Why one product could not be reserved, as Catalog reports it (reason: NOT_FOUND, INACTIVE, INSUFFICIENT_STOCK). */
public record ShortItem(long productId, int requested, int available, String reason) {
}
