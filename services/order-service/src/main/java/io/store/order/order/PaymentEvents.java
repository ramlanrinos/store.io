package io.store.order.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Applies a verified webhook event from Payment (ADR-0009). The event is stored only after it was applied, so if
 * applying fails Payment's retry gets a second chance, and because applying is idempotent two copies of the same
 * event at the same moment still change the order once.
 */
@Service
public class PaymentEvents {

    public static final String SUCCEEDED = "PAYMENT_SUCCEEDED";

    private static final Logger log = LoggerFactory.getLogger(PaymentEvents.class);

    private final OrderWriter writer;
    private final PaymentOutcomes outcomes;

    PaymentEvents(OrderWriter writer, PaymentOutcomes outcomes) {
        this.writer = writer;
        this.outcomes = outcomes;
    }

    public void apply(String eventId, String type, long orderId, long paymentId) {
        if (writer.eventSeen(eventId)) {
            return;
        }
        if (!SUCCEEDED.equals(type)) {
            log.warn("Ignoring payment event {} of unknown type {}.", eventId, type);
            return;
        }
        outcomes.succeeded(orderId, paymentId);
        writer.recordEvent(eventId);
    }
}
