package io.store.cart.web;

import io.store.cart.cart.CartItem;

/** What a change to the cart answers: the line as stored. The browser asks for the whole cart again to see totals. */
public record CartItemResponse(long productId, int quantity) {

    static CartItemResponse from(CartItem item) {
        return new CartItemResponse(item.getProductId(), item.getQuantity());
    }
}
