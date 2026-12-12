package io.store.catalog.category;

/** A product was sent with a category id that does not exist. The caller made a bad request, so this maps to 400. */
public class CategoryNotFoundException extends RuntimeException {

    public CategoryNotFoundException(Long id) {
        super("Category " + id + " does not exist.");
    }
}
