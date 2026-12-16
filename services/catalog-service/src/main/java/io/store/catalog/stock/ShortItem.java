package io.store.catalog.stock;

/** Why one product could not be reserved: what was asked for, what is available and the reason. */
public record ShortItem(long productId, int requested, int available, Reason reason) {

    public enum Reason {
        /** There is no such product. */
        NOT_FOUND,
        /** The product was soft-deleted, so it cannot be sold. */
        INACTIVE,
        /** The product exists but has fewer units than requested. */
        INSUFFICIENT_STOCK
    }
}
