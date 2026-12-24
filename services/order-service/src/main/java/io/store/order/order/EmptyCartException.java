package io.store.order.order;

/** Checkout was asked for with nothing in the cart. Becomes a 400. */
public class EmptyCartException extends RuntimeException {

    public EmptyCartException() {
        super("The cart is empty.");
    }
}
