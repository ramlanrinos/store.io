package io.store.order.order;

import java.time.Instant;
import java.util.List;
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

    /** The order that this customer's checkout key created, with its lines, if there is one. */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    /**
     * Changes the status only if it still is {@code from}. The check and the change are one SQL statement, so two
     * requests at the same moment cannot both win. Returns 1 if this call changed it, 0 if not.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = :to where o.id = :id and o.status = :from")
    int transition(@Param("id") long id, @Param("from") OrderStatus from, @Param("to") OrderStatus to);

    /** The order with its lines, whoever owns it (admin only). */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsById(Long id);

    /** Admin list. A null filter means "any". */
    @Query("select o from Order o where (:status is null or o.status = :status) "
            + "and (:customerId is null or o.customerId = :customerId)")
    Page<Order> search(@Param("status") OrderStatus status, @Param("customerId") UUID customerId, Pageable pageable);

    /**
     * An admin moves a paid order forward (PAID to PROCESSING to SHIPPED to DELIVERED). One statement checks the
     * current status and that no refund is in progress, so two admins clicking at once cannot both win, and an order
     * that is being refunded cannot be shipped. Returns 1 if this call changed it, 0 if not.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = :to where o.id = :id and o.status = :from and o.refundClaimed = false")
    int advance(@Param("id") long id, @Param("from") OrderStatus from, @Param("to") OrderStatus to);

    /**
     * A refund of a PAID or PROCESSING order starts: from now on the order cannot move forward. Returns 1 if this
     * call made the claim, 0 if the order is not refundable or the claim was already made.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.refundClaimed = true where o.id = :id and o.refundClaimed = false and o.status in "
            + "(io.store.order.order.OrderStatus.PAID, io.store.order.order.OrderStatus.PROCESSING)")
    int claimRefund(@Param("id") long id);

    /** The refund went through: PAID or PROCESSING to REFUNDED. A shipped order never matches. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = io.store.order.order.OrderStatus.REFUNDED where o.id = :id and o.status in "
            + "(io.store.order.order.OrderStatus.PAID, io.store.order.order.OrderStatus.PROCESSING)")
    int markRefunded(@Param("id") long id);

    // The payment updates below are single conditional statements, like transition(): the check and the change
    // happen together, so a double click or a repeated webhook changes the order once. Each returns 1 if this call
    // changed the order, 0 if not.

    /** An attempt succeeded: PENDING_PAYMENT to PAID. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = io.store.order.order.OrderStatus.PAID, o.paymentId = :paymentId, "
            + "o.paymentPending = false where o.id = :id and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT")
    int markPaid(@Param("id") long id, @Param("paymentId") long paymentId);

    /**
     * Attempt number {@code attempt} was declined. It only counts if it is the next one in line, so a repeat of the
     * same answer is counted once.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.failedAttempts = :attempt, o.paymentPending = false where o.id = :id "
            + "and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT and o.failedAttempts = :attempt - 1")
    int markDeclined(@Param("id") long id, @Param("attempt") int attempt);

    /** An attempt was accepted but has not finished (DELAYED). Only if no attempt is pending already. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.paymentId = :paymentId, o.paymentPending = true where o.id = :id "
            + "and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT and o.paymentPending = false")
    int markPaymentPending(@Param("id") long id, @Param("paymentId") long paymentId);

    /** Too many declined attempts: PENDING_PAYMENT to FAILED. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = io.store.order.order.OrderStatus.FAILED where o.id = :id "
            + "and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT and o.paymentPending = false "
            + "and o.failedAttempts >= :maxAttempts")
    int failWhenOutOfAttempts(@Param("id") long id, @Param("maxAttempts") int maxAttempts);

    /** The customer cancels an unpaid order: only if no attempt is still pending. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = io.store.order.order.OrderStatus.CANCELLED where o.id = :id "
            + "and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT and o.paymentPending = false")
    int cancelUnpaid(@Param("id") long id);

    /** The oldest unpaid orders created before {@code cutoff}, for the timeout job. */
    @Query("select o.id from Order o where o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT "
            + "and o.createdAt < :cutoff order by o.id")
    List<Long> findTimedOutIds(@Param("cutoff") Instant cutoff, Pageable page);

    /** Not paid in time: PENDING_PAYMENT to FAILED. Any pending attempt is given up too. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Order o set o.status = io.store.order.order.OrderStatus.FAILED, o.paymentPending = false "
            + "where o.id = :id and o.status = io.store.order.order.OrderStatus.PENDING_PAYMENT")
    int failTimedOut(@Param("id") long id);

    /** Remembers a webhook event as applied. Returns 0 if it was recorded before. */
    @Transactional
    @Modifying
    @Query(value = "insert ignore into payment_events (event_id) values (:eventId)", nativeQuery = true)
    int recordEvent(@Param("eventId") String eventId);

    @Query(value = "select count(*) from payment_events where event_id = :eventId", nativeQuery = true)
    long eventCount(@Param("eventId") String eventId);

    /** The dashboard numbers for all time: one row per status that has orders (counts and sums done by MySQL). */
    @Query("select o.status as status, count(o) as orders, sum(o.total) as total from Order o group by o.status")
    List<StatusTotal> totalsByStatus();

    /** The same, for orders created at or after {@code from}. */
    @Query("select o.status as status, count(o) as orders, sum(o.total) as total from Order o "
            + "where o.createdAt >= :from group by o.status")
    List<StatusTotal> totalsByStatusSince(@Param("from") Instant from);
}
