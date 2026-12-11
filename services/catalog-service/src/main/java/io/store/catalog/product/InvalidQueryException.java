package io.store.catalog.product;

/** The client asked for something the API does not allow (unknown sort field, minPrice above maxPrice...). */
public class InvalidQueryException extends RuntimeException {

    public InvalidQueryException(String message) {
        super(message);
    }
}
