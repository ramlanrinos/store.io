package io.store.order.order;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The order states and the only moves between them (ADR-0009). This table is the one place that says what is
 * allowed; the code that changes a status asks it first.
 *
 * <pre>
 * PENDING -> PENDING_PAYMENT | CANCELLED           (checkout: stock reserved, or checkout failed)
 * PENDING_PAYMENT -> PAID | FAILED | CANCELLED     (paid, out of attempts, customer cancelled)
 * PAID -> PROCESSING | REFUNDED                    (admin starts work, or the order is refunded)
 * PROCESSING -> SHIPPED | REFUNDED                 (admin ships, or the order is refunded)
 * SHIPPED -> DELIVERED                             (admin marks it delivered; no refund after shipping, ADR-0010)
 * DELIVERED, FAILED, CANCELLED, REFUNDED: final
 * </pre>
 */
public enum OrderStatus {
    /** Internal: checkout is running, stock is not reserved yet. */
    PENDING,
    /** Stock is reserved, nothing is paid. The customer can pay. */
    PENDING_PAYMENT,
    PAID,
    /** M6: an admin has started to pack the order. */
    PROCESSING,
    SHIPPED,
    DELIVERED,
    FAILED,
    CANCELLED,
    REFUNDED;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED.put(PENDING, EnumSet.of(PENDING_PAYMENT, CANCELLED));
        ALLOWED.put(PENDING_PAYMENT, EnumSet.of(PAID, FAILED, CANCELLED));
        ALLOWED.put(PAID, EnumSet.of(PROCESSING, REFUNDED));
        ALLOWED.put(PROCESSING, EnumSet.of(SHIPPED, REFUNDED));
        ALLOWED.put(SHIPPED, EnumSet.of(DELIVERED));
        ALLOWED.put(DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(FAILED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(CANCELLED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(REFUNDED, EnumSet.noneOf(OrderStatus.class));
    }

    public boolean canMoveTo(OrderStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    /** A programming error if code tries a move that is not in the table (the checks above it give the 409). */
    void requireMoveTo(OrderStatus next) {
        if (!canMoveTo(next)) {
            throw new IllegalStateException("An order cannot move from " + this + " to " + next + ".");
        }
    }
}
