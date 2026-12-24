package io.store.order.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** Body of POST /api/v1/orders. The items come from the customer's cart, never from the request. */
public record CheckoutRequest(@NotNull @Valid ShippingRequest shipping) {
}
