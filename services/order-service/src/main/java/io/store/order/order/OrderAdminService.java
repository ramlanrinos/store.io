package io.store.order.order;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.order.audit.AuditAction;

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
    private final OrderService orderService;

    public OrderAdminService(OrderRepository orders, OrderWriter writer, OrderService orderService) {
        this.orders = orders;
        this.writer = writer;
        this.orderService = orderService;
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
    public AdminOrderView process(UUID adminId, long orderId) {
        return move(adminId, orderId, OrderStatus.PAID, OrderStatus.PROCESSING, AuditAction.ORDER_PROCESSED);
    }

    /** PROCESSING to SHIPPED. */
    public AdminOrderView ship(UUID adminId, long orderId) {
        return move(adminId, orderId, OrderStatus.PROCESSING, OrderStatus.SHIPPED, AuditAction.ORDER_SHIPPED);
    }

    /** SHIPPED to DELIVERED. */
    public AdminOrderView deliver(UUID adminId, long orderId) {
        return move(adminId, orderId, OrderStatus.SHIPPED, OrderStatus.DELIVERED, AuditAction.ORDER_DELIVERED);
    }

    private AdminOrderView move(UUID adminId, long orderId, OrderStatus from, OrderStatus to, AuditAction action) {
        if (!orders.existsById(orderId)) {
            throw new OrderNotFoundException(orderId);
        }
        if (!writer.advance(orderId, from, to, adminId, action)) {
            Order now = orders.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
            throw new OrderNotAdvanceableException(orderId, now.getStatus(), to,
                    now.getStatus() == from && now.isRefundClaimed());
        }
        return get(orderId);
    }

    /**
     * Refunds a PAID or PROCESSING order (ADR-0010): the same claim, Payment refund, stock release and REFUNDED as the
     * customer's cancel, plus an audit entry saved with the status change. A second call, or a shipped or delivered
     * order, is a 409; if Payment or Catalog is down it is a 503 and the order stays claimed, so a retry finishes it.
     */
    public AdminOrderView refund(UUID adminId, long orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
        orderService.refundClaimed(order, adminId);
        return get(orderId);
    }
}
