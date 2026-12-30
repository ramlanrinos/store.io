package io.store.payment.payment;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes a new payment and its CHARGE record in ONE transaction. It is a separate bean so that PaymentService can
 * catch a unique-constraint failure after the transaction has been rolled back, and then decide what it means
 * (the same key again, or a second live payment for the order).
 */
@Component
class PaymentWriter {

    private final PaymentRepository payments;
    private final PaymentTransactionRepository transactions;

    PaymentWriter(PaymentRepository payments, PaymentTransactionRepository transactions) {
        this.payments = payments;
        this.transactions = transactions;
    }

    @Transactional
    Payment insert(String idempotencyKey, String requestHash, NewPayment request) {
        PaymentStatus status = switch (request.scenario()) {
            case SUCCESS -> PaymentStatus.SUCCEEDED;
            case DECLINED -> PaymentStatus.FAILED;
            case DELAYED -> PaymentStatus.PENDING;
        };
        // saveAndFlush sends the INSERT now, so a unique-constraint failure surfaces inside this method.
        Payment payment = payments.saveAndFlush(new Payment(request.orderId(), request.customerId(),
                request.amount(), request.scenario(), status, idempotencyKey, requestHash));
        transactions.save(new PaymentTransaction(payment.getId(), TransactionType.CHARGE, payment.getAmount(), status));
        return payment;
    }
}
