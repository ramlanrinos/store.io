package io.store.catalog.stock;

/** The order already has a reservation with different items, or another request is reserving it right now. */
public class ReservationConflictException extends RuntimeException {

    public ReservationConflictException(String message) {
        super(message);
    }
}
