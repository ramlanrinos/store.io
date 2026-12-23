package io.store.cart.catalog;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The part of Catalog's product answer that Cart uses. Other fields are ignored. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CatalogProduct(long id, String name, BigDecimal price, int stockQuantity, String imageUrl) {
}
