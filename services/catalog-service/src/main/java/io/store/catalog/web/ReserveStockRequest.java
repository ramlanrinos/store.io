package io.store.catalog.web;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import io.store.catalog.stock.StockItem;

/** Body of POST /api/v1/internal/stock/reservations: which order, and how many units of which products. */
public record ReserveStockRequest(
        @NotNull @Positive Long orderId,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Item> items) {

    public record Item(@NotNull @Positive Long productId, @NotNull @Min(1) Integer quantity) {
    }

    List<StockItem> toStockItems() {
        return items.stream().map(i -> new StockItem(i.productId(), i.quantity())).toList();
    }
}
