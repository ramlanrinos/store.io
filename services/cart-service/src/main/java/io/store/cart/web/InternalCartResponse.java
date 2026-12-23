package io.store.cart.web;

import java.util.List;
import java.util.UUID;

import io.store.cart.cart.CartItem;

/** What the Order service reads at checkout: product ids and quantities only. Order gets prices from Catalog. */
public record InternalCartResponse(UUID customerId, List<Item> items) {

    public record Item(long productId, int quantity) {
    }

    static InternalCartResponse from(UUID customerId, List<CartItem> items) {
        return new InternalCartResponse(customerId,
                items.stream().map(i -> new Item(i.getProductId(), i.getQuantity())).toList());
    }
}
