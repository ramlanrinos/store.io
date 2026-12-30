package io.store.payment.payment;

/** Only a SUCCEEDED payment can be refunded (ADR-0009). A pending or failed one was never paid: answered with 409. */
public class PaymentNotRefundableException extends RuntimeException {

    public PaymentNotRefundableException(long paymentId, PaymentStatus status) {
        super("Payment " + paymentId + " is " + status + " and cannot be refunded. Only a successful payment can be.");
    }
}
