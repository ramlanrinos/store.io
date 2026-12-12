package io.store.catalog.web;

import java.math.BigDecimal;
import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.store.catalog.product.Product;
import io.store.catalog.product.ProductQuery;
import io.store.catalog.product.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Admin product management (ADR-0007). Every route here needs ROLE_ADMIN: the rule lives in SecurityConfig
 * (/api/v1/admin/**), not in this class. Delete is a soft delete.
 */
@RestController
@RequestMapping("/api/v1/admin/products")
public class AdminProductController {

    private final ProductService products;

    public AdminProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping
    public PageResponse<AdminProductResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) int size,
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) @DecimalMin("0") BigDecimal minPrice,
            @RequestParam(required = false) @DecimalMin("0") BigDecimal maxPrice,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        ProductQuery query = new ProductQuery(q, categoryId, minPrice, maxPrice);
        return PageResponse.from(products.listForAdmin(query, active, page, size, sort),
                AdminProductResponse::from);
    }

    @GetMapping("/{id}")
    public AdminProductResponse get(@PathVariable Long id) {
        return AdminProductResponse.from(products.getForAdmin(id));
    }

    @PostMapping
    public ResponseEntity<AdminProductResponse> create(@Valid @RequestBody ProductRequest request) {
        Product created = products.create(request.toCommand());
        return ResponseEntity.created(URI.create("/api/v1/admin/products/" + created.getId()))
                .body(AdminProductResponse.from(created));
    }

    @PutMapping("/{id}")
    public AdminProductResponse update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return AdminProductResponse.from(products.update(id, request.toCommand()));
    }

    /** Soft delete: the product disappears from the public API but its row stays. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        products.deactivate(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/restore")
    public AdminProductResponse restore(@PathVariable Long id) {
        return AdminProductResponse.from(products.restore(id));
    }
}
