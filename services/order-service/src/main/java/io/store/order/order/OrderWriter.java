package io.store.order.order;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import io.store.order.client.ReservedLine;

/**
 * The short database transactions of checkout. They are kept apart from {@link OrderService} on purpose: the
 * service calls other services over HTTP, and no database transaction may stay open during such a call.
 */
@Component
class OrderWriter {

    private final OrderRepository orders;

    OrderWriter(OrderRepository orders) {
        this.orders = orders;
    }

    /** Step 1 of checkout: the order exists as PENDING, so it has the id that the stock reservation needs. */
    @Transactional
    Order createPending(UUID customerId, ShippingAddress address) {
        return orders.save(Order.pending(customerId, address));
    }

    /** Stores the snapshot lines and the total and sets CONFIRMED, all in one transaction. */
    @Transactional
    void confirm(long orderId, List<ReservedLine> lines) {
        Order order = orders.findById(orderId).orElseThrow(() -> new IllegalStateException("Order " + orderId + " disappeared."));
        order.confirm(lines);
    }

    /** PENDING to CANCELLED (checkout failed). Never touches an order that is already CONFIRMED. */
    void cancelPending(long orderId) {
        orders.transition(orderId, OrderStatus.PENDING, OrderStatus.CANCELLED);
    }

    /** CONFIRMED to CANCELLED (customer cancel). False if the order was not CONFIRMED any more. */
    boolean cancelConfirmed(long orderId) {
        return orders.transition(orderId, OrderStatus.CONFIRMED, OrderStatus.CANCELLED) == 1;
    }
}
