package io.store.order.order;

/** PENDING while checkout runs, then CONFIRMED or CANCELLED. Payment states arrive in M5. */
public enum OrderStatus {
    PENDING, CONFIRMED, CANCELLED
}
