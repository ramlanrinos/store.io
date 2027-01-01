package io.store.order.web;

import java.util.UUID;

import io.store.order.order.AdminOrderView;

/** An order as an admin sees it: the normal order, its owner, and whether a refund is in progress. */
public record AdminOrderResponse(UUID customerId, boolean refundInProgress, OrderResponse order) {

    static AdminOrderResponse from(AdminOrderView view) {
        return new AdminOrderResponse(view.customerId(), view.refundInProgress(), OrderResponse.from(view.order()));
    }
}
