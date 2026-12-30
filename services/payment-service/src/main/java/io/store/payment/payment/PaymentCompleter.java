package io.store.payment.payment;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finishes ONE delayed payment in ONE transaction: the payment and its CHARGE record both become SUCCEEDED, or
 * neither does. It is a separate bean so the transaction is committed before the caller sends the webhook (Order
 * must never hear about an outcome that the database does not have yet).
 */
@Component
class PaymentCompleter {

    private final PaymentRepository payments;
    private final PaymentTransactionRepository transactions;

    PaymentCompleter(PaymentRepository payments, PaymentTransactionRepository transactions) {
        this.payments = payments;
        this.transactions = transactions;
    }

    /**
     * @return true only for the caller that really moved the payment from PENDING to SUCCEEDED. The UPDATE has
     *         "AND status = PENDING" in it, so when two job runs race, the database lets exactly one of them win.
     */
    @Transactional
    boolean complete(long paymentId) {
        if (payments.markDelayedSucceeded(paymentId) == 0) {
            return false;
        }
        transactions.markChargeSucceeded(paymentId);
        return true;
    }
}
