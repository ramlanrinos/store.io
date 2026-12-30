package io.store.order.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** What Order needs from Payment's answer: the payment's id and how it stands. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentResult(long id, Status status) {

    /** The same names as Payment's own statuses. */
    public enum Status {
        PENDING, SUCCEEDED, FAILED, REFUNDED
    }
}
