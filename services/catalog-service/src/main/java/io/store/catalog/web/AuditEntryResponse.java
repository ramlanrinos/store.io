package io.store.catalog.web;

import java.time.Instant;
import java.util.UUID;

import io.store.catalog.audit.AuditAction;
import io.store.catalog.audit.AuditEntry;

/** One line of the audit log as the admin API returns it. Same fields as the Auth audit log. */
public record AuditEntryResponse(long id, UUID actorId, AuditAction action, String targetType, String targetId,
        String details, Instant createdAt) {

    public static AuditEntryResponse from(AuditEntry e) {
        return new AuditEntryResponse(e.getId(), e.getActorId(), e.getAction(), e.getTargetType(), e.getTargetId(),
                e.getDetails(), e.getCreatedAt());
    }
}
