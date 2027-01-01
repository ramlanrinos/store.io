package io.store.order.audit;

/** What an admin did to an order. Stored as text, so new actions can be added without a migration. */
public enum AuditAction {
    ORDER_PROCESSED,
    ORDER_SHIPPED,
    ORDER_DELIVERED,
    ORDER_REFUNDED
}
