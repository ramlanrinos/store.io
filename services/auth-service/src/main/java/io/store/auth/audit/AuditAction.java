package io.store.auth.audit;

/** What an admin did. Stored as text, so new actions can be added without a migration. */
public enum AuditAction {
    USER_LOCKED,
    USER_UNLOCKED
}
