package io.store.payment.payment;

import java.util.Optional;
import java.util.UUID;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** Only the owner's payment: someone else's id looks exactly like an id that does not exist. */
    /** Is there a pending or succeeded payment for this order? (active_order_id is set only for those.) */
    boolean existsByActiveOrderId(Long orderId);

    Optional<Payment> findByIdAndCustomerId(Long id, UUID customerId);

    /**
     * DELAYED payments that are still PENDING and older than the delay. The age is measured by MySQL's clock (the same
     * clock that wrote created_at), so the application and the database cannot disagree about "now".
     */
    @Query(value = """
            SELECT id FROM payments
            WHERE scenario = 'DELAYED' AND status = 'PENDING'
              AND created_at <= CURRENT_TIMESTAMP(6) - INTERVAL :seconds SECOND
            ORDER BY id LIMIT 100""", nativeQuery = true)
    List<Long> findDueDelayedIds(@Param("seconds") int seconds);

    /**
     * PENDING to SUCCEEDED for one DELAYED payment, only if it is still PENDING. active_order_id stays as it is,
     * because PENDING and SUCCEEDED are both "live". Returns 1 for the winner and 0 for anyone who came too late.
     */
    @Modifying
    @Query("""
            update Payment p set p.status = io.store.payment.payment.PaymentStatus.SUCCEEDED
            where p.id = :id and p.scenario = io.store.payment.payment.Scenario.DELAYED
              and p.status = io.store.payment.payment.PaymentStatus.PENDING""")
    int markDelayedSucceeded(@Param("id") long id);

    /**
     * SUCCEEDED to REFUNDED, only if the payment is still SUCCEEDED. REFUNDED is not a live status, so the same
     * statement clears active_order_id (a bulk UPDATE does not run the entity's own setStatus logic). Returns 1 for
     * the winner and 0 for anyone who came too late or whose payment was never SUCCEEDED.
     */
    @Modifying
    @Query("""
            update Payment p set p.status = io.store.payment.payment.PaymentStatus.REFUNDED, p.activeOrderId = null
            where p.id = :id and p.status = io.store.payment.payment.PaymentStatus.SUCCEEDED""")
    int markRefunded(@Param("id") long id);
}
