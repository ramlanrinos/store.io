package io.store.order.order;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Page<Order> findByCustomerId(UUID customerId, Pageable pageable);

    /** The order with its lines, but only if it belongs to this customer. */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsByIdAndCustomerId(Long id, UUID customerId);

    Optional<Order> findByIdAndCustomerId(Long id, UUID customerId);

    /**
     * Changes the status only if it still is {@code from}. The check and the change are one SQL statement, so two
     * requests at the same moment cannot both win. Returns 1 if this call changed it, 0 if not.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = :to where o.id = :id and o.status = :from")
    int transition(@Param("id") long id, @Param("from") OrderStatus from, @Param("to") OrderStatus to);
}
