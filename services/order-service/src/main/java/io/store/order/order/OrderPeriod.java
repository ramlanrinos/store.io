package io.store.order.order;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** The period of the admin summary. It is counted from the order's creation time (Order has no paid-at time yet). */
public enum OrderPeriod {
    ALL(null),
    LAST_7_DAYS(Duration.ofDays(7)),
    LAST_30_DAYS(Duration.ofDays(30));

    private final Duration length;

    OrderPeriod(Duration length) {
        this.length = length;
    }

    /** The start of the period, or null for all time. */
    Instant from(Clock clock) {
        return length == null ? null : Instant.now(clock).minus(length);
    }
}
