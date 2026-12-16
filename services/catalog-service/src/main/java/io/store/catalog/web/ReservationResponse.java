package io.store.catalog.web;

import java.math.BigDecimal;
import java.util.List;

import io.store.catalog.stock.Reservation;

/** What Order gets back: the reserved lines with the name and price at the moment the stock was taken. */
public record ReservationResponse(long orderId, List<Line> items) {

    public record Line(long productId, String name, BigDecimal unitPrice, int quantity) {
    }

    static ReservationResponse from(Reservation reservation) {
        return new ReservationResponse(reservation.orderId(), reservation.items().stream()
                .map(i -> new Line(i.productId(), i.name(), i.unitPrice(), i.quantity()))
                .toList());
    }
}
