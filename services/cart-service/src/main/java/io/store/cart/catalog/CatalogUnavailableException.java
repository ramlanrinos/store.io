package io.store.cart.catalog;

/** Catalog could not be reached in time, or answered with an error. The customer can simply try again. */
public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
