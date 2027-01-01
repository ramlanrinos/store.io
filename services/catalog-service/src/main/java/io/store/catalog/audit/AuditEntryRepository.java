package io.store.catalog.audit;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Deliberately NOT a JpaRepository: the only things the application can do with the log are add an entry and read.
 * There is no update and no delete method to call by mistake.
 */
public interface AuditEntryRepository extends Repository<AuditEntry, Long> {

    AuditEntry save(AuditEntry entry);

    /** A null filter means "any". */
    @Query("select e from AuditEntry e where (:action is null or e.action = :action) "
            + "and (:actorId is null or e.actorId = :actorId)")
    Page<AuditEntry> search(@Param("action") AuditAction action, @Param("actorId") UUID actorId, Pageable pageable);
}
