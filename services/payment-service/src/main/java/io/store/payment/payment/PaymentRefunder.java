package io.store.payment.payment;

import java.math.BigDecimal;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refunds ONE payment in ONE transaction: the payment becomes REFUNDED and the REFUND record is written, or neither
 * happens. A separate bean (like {@link PaymentCompleter}) so the transaction is committed when the call returns.
 */
@Component
class PaymentRefunder {

    private final PaymentRepository payments;
    private final PaymentTransactionRepository transactions;

    PaymentRefunder(PaymentRepository payments, PaymentTransactionRepository transactions) {
        this.payments = payments;
        this.transactions = transactions;
    }

    /**
     * @return true only for the caller that really moved the payment from SUCCEEDED to REFUNDED. The UPDATE has
     *         "AND status = SUCCEEDED" in it, so when two refunds race, the database lets exactly one of them win
     *         and only the winner writes the REFUND record.
     */
    @Transactional
    boolean refund(long paymentId, BigDecimal amount) {
        if (payments.markRefunded(paymentId) == 0) {
            return false;
        }
        transactions.save(new PaymentTransaction(paymentId, TransactionType.REFUND, amount, PaymentStatus.SUCCEEDED));
        return true;
    }
}
