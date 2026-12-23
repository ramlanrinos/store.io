package io.store.cart.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Body of POST /api/v1/cart/items. */
public record AddItemRequest(@NotNull @Positive Long productId, @NotNull @Min(1) @Max(10) Integer quantity) {
}
