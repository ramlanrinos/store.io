package io.store.order.client;

import java.util.List;

/** Catalog could not reserve everything. Carries one entry per short product. Becomes a 409. */
public class InsufficientStockException extends RuntimeException {

    private final transient List<ShortItem> shortItems;

    public InsufficientStockException(List<ShortItem> shortItems) {
        super("Some products are no longer available in the requested quantity.");
        this.shortItems = List.copyOf(shortItems);
    }

    public List<ShortItem> getShortItems() {
        return shortItems;
    }
}
