package io.store.cart.cart;

/** The product does not exist or is no longer sold (Catalog does not return inactive products). */
public class ProductNotAvailableException extends RuntimeException {

    public ProductNotAvailableException(long productId) {
        super("Product " + productId + " is not available.");
    }
}
