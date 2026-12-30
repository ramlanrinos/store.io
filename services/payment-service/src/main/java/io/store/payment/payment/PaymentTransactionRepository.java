package io.store.payment.payment;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, Long> {

    /** The CHARGE record of a payment that has just finished: PENDING becomes SUCCEEDED. */
    @Modifying
    @Query("""
            update PaymentTransaction t set t.outcome = io.store.payment.payment.PaymentStatus.SUCCEEDED
            where t.paymentId = :paymentId and t.type = io.store.payment.payment.TransactionType.CHARGE
              and t.outcome = io.store.payment.payment.PaymentStatus.PENDING""")
    int markChargeSucceeded(@Param("paymentId") long paymentId);

    /** A payment's history, oldest first. */
    List<PaymentTransaction> findByPaymentIdOrderByIdAsc(long paymentId);
}
