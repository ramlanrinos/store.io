package io.store.catalog.stock;

import java.util.List;

/** The result of reserving stock. {@code created} is false when the same order had already reserved it. */
public record Reservation(long orderId, List<ReservedItem> items, boolean created) {
}
