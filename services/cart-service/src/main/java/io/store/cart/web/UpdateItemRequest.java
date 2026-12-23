package io.store.cart.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Body of PUT /api/v1/cart/items/{productId}. */
public record UpdateItemRequest(@NotNull @Min(1) @Max(10) Integer quantity) {
}
