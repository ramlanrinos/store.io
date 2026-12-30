package io.store.order.web;

/** The webhook's signature does not match, or its timestamp is missing, malformed or too old. Becomes a 401. */
public class InvalidWebhookException extends RuntimeException {

    public InvalidWebhookException(String reason) {
        super(reason);
    }
}
