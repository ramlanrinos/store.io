package io.store.order.order;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What an admin may do with orders (ADR-0010): list and open any order, and move a paid order through fulfilment
 * (PAID to PROCESSING to SHIPPED to DELIVERED). Each move is one conditional update: the order must be in the
 * expected status and must not be being refunded. Anything else is a 409, which is also what the loser of two
 * simultaneous clicks sees.
 */
@Service
public class OrderAdminService {

    static final int MAX_PAGE_SIZE = 100;

    private final OrderRepository orders;
    private final OrderWriter writer;

    public OrderAdminService(OrderRepository orders, OrderWriter writer) {
        this.orders = orders;
        this.writer = writer;
    }

    /** Newest first. A null status or customer means "any". The page size is capped. */
    @Transactional(readOnly = true)
    public Page<AdminOrderSummary> list(OrderStatus status, UUID customerId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var pageable = PageRequest.of(Math.max(page, 0), safeSize, Sort.by(Sort.Direction.DESC, "id"));
        return orders.search(status, customerId, pageable).map(AdminOrderSummary::from);
    }

    @Transactional(readOnly = true)
    public AdminOrderView get(long orderId) {
        return orders.findWithItemsById(orderId).map(AdminOrderView::from)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /** PAID to PROCESSING. */
    public AdminOrderView process(long orderId) {
        return move(orderId, OrderStatus.PAID, OrderStatus.PROCESSING);
    }

    /** PROCESSING to SHIPPED. */
    public AdminOrderView ship(long orderId) {
        return move(orderId, OrderStatus.PROCESSING, OrderStatus.SHIPPED);
    }

    /** SHIPPED to DELIVERED. */
    public AdminOrderView deliver(long orderId) {
        return move(orderId, OrderStatus.SHIPPED, OrderStatus.DELIVERED);
    }

    private AdminOrderView move(long orderId, OrderStatus from, OrderStatus to) {
        if (!orders.existsById(orderId)) {
            throw new OrderNotFoundException(orderId);
        }
        if (!writer.advance(orderId, from, to)) {
            Order now = orders.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
            throw new OrderNotAdvanceableException(orderId, now.getStatus(), to,
                    now.getStatus() == from && now.isRefundClaimed());
        }
        return get(orderId);
    }
}
