package io.store.catalog.audit;

/** What an admin did to a product. Stored as text, so new actions can be added without a migration. */
public enum AuditAction {
    PRODUCT_CREATED,
    PRODUCT_UPDATED,
    PRODUCT_DELETED,
    PRODUCT_RESTORED
}
