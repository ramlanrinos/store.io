package io.store.catalog.audit;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The audit log of admin actions (ADR-0010).
 *
 * {@link #record} needs a transaction that is already running (MANDATORY). So an entry is always saved in the same
 * transaction as the change it describes: both are saved, or neither is. Calling it without a transaction fails
 * instead of quietly writing an entry on its own.
 */
@Component
public class AuditLog {

    static final int MAX_PAGE_SIZE = 100;

    private final AuditEntryRepository entries;
    private final Clock clock;

    public AuditLog(AuditEntryRepository entries, Clock clock) {
        this.entries = entries;
        this.clock = clock;
    }

    /** The actor must come from the verified token, never from a request body. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actorId, AuditAction action, String targetType, String targetId, String details) {
        entries.save(new AuditEntry(actorId, action, targetType, targetId, details, Instant.now(clock)));
    }

    /** Newest first, with the id as tiebreak. The page size is capped. */
    @Transactional(readOnly = true)
    public Page<AuditEntry> list(AuditAction action, UUID actorId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        return entries.search(action, actorId, PageRequest.of(Math.max(page, 0), safeSize, sort));
    }
}
