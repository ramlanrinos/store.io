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
}
