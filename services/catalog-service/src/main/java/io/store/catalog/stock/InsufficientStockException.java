package io.store.catalog.stock;

import java.util.List;

/** At least one product could not be reserved. Thrown inside the transaction, so every change is rolled back. */
public class InsufficientStockException extends RuntimeException {

    private final transient List<ShortItem> shortItems;

    public InsufficientStockException(List<ShortItem> shortItems) {
        super("Not enough stock for " + shortItems.size() + " item(s).");
        this.shortItems = List.copyOf(shortItems);
    }

    public List<ShortItem> getShortItems() {
        return shortItems;
    }
}
