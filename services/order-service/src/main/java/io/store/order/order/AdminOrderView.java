package io.store.order.order;

import java.util.UUID;

/** An order as an admin sees it: the normal order plus who owns it and whether a refund is in progress. */
public record AdminOrderView(UUID customerId, boolean refundInProgress, OrderView order) {

    static AdminOrderView from(Order order) {
        return new AdminOrderView(order.getCustomerId(), order.isRefundClaimed(), OrderView.from(order));
    }
}
