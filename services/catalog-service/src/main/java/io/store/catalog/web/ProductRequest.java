package io.store.catalog.web;

import java.math.BigDecimal;

import io.store.catalog.product.ProductCommand;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The body of an admin create or update. Money is a BigDecimal with at most 2 decimals (LKR cents), never a double.
 * The image URL must be http(s): the storefront will render it, so other schemes (javascript:, data:) are refused.
 */
public record ProductRequest(
        @NotNull Long categoryId,
        @NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 5000) String description,
        @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal price,
        @NotNull @Min(0) Integer stockQuantity,
        @Size(max = 500) @Pattern(regexp = "^$|^https?://\\S+$", message = "must be an http or https URL") String imageUrl,
        Boolean active) {

    ProductCommand toCommand() {
        return new ProductCommand(categoryId, name, description, price, stockQuantity, imageUrl, active);
    }
}
