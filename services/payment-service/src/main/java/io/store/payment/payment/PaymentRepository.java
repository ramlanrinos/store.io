package io.store.payment.payment;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** Only the owner's payment: someone else's id looks exactly like an id that does not exist. */
    /** Is there a pending or succeeded payment for this order? (active_order_id is set only for those.) */
    boolean existsByActiveOrderId(Long orderId);

    Optional<Payment> findByIdAndCustomerId(Long id, UUID customerId);
}
