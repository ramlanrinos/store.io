package io.store.payment.payment;

public enum PaymentStatus {
    PENDING, SUCCEEDED, FAILED, REFUNDED;

    /** A live payment blocks a second payment for the same order. A failed one does not, so the customer can retry. */
    public boolean isLive() {
        return this == PENDING || this == SUCCEEDED;
    }
}
