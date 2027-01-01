package io.store.auth.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    boolean existsByEmail(String email);

    Optional<User> findByEmail(String email);

    /** Admin list. A null filter means "any". */
    @Query("select u from User u where (:role is null or u.role = :role) and (:status is null or u.status = :status)")
    Page<User> search(@Param("role") Role role, @Param("status") AccountStatus status, Pageable pageable);

    /**
     * Customer counts for the admin dashboard in one statement: all, active, locked, and registered at or after
     * {@code since}. Admins are not customers. An empty table gives zeros (the sums are wrapped in coalesce).
     */
    @Query("select count(u) as total, "
            + "coalesce(sum(case when u.status = io.store.auth.user.AccountStatus.ACTIVE then 1 else 0 end), 0) as active, "
            + "coalesce(sum(case when u.status = io.store.auth.user.AccountStatus.LOCKED then 1 else 0 end), 0) as locked, "
            + "coalesce(sum(case when u.createdAt >= :since then 1 else 0 end), 0) as recent "
            + "from User u where u.role = io.store.auth.user.Role.CUSTOMER")
    CustomerCounts customerCounts(@Param("since") java.time.Instant since);
}
