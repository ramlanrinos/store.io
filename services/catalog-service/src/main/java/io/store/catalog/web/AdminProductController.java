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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import io.store.catalog.docs.OpenApiConfig;

@Tag(name = "Admin products", description = "ADMIN only: manage products, including inactive ones")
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

    @Operation(summary = "List all products, inactive too", security = @SecurityRequirement(name = OpenApiConfig.BEARER),
            description = "Same filters and paging as the public list, plus active=true or false.")
    @ApiResponse(responseCode = "200", description = "A page of products")
    @ApiResponse(responseCode = "400", description = "A bad parameter", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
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
        ProductQuery query = new ProductQuery(q, categoryId, minPrice, maxPrice, null);
        return PageResponse.from(products.listForAdmin(query, active, page, size, sort),
                AdminProductResponse::from);
    }

    @Operation(summary = "Get one product, active or not", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "The product")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such product", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public AdminProductResponse get(@PathVariable Long id) {
        return AdminProductResponse.from(products.getForAdmin(id));
    }

    @Operation(summary = "Create a product", security = @SecurityRequirement(name = OpenApiConfig.BEARER),
            description = "Starts active unless \"active\" is false. The Location header points to the new product.")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "400", description = "Invalid input, or the category does not exist", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    public ResponseEntity<AdminProductResponse> create(@Valid @RequestBody ProductRequest request) {
        Product created = products.create(request.toCommand());
        return ResponseEntity.created(URI.create("/api/v1/admin/products/" + created.getId()))
                .body(AdminProductResponse.from(created));
    }

    @Operation(summary = "Replace the editable fields of a product", security = @SecurityRequirement(name = OpenApiConfig.BEARER),
            description = "An omitted \"active\" keeps the current value.")
    @ApiResponse(responseCode = "200", description = "Updated")
    @ApiResponse(responseCode = "400", description = "Invalid input, or the category does not exist", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such product", content = @Content(mediaType = "application/problem+json"))
    @PutMapping("/{id}")
    public AdminProductResponse update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return AdminProductResponse.from(products.update(id, request.toCommand()));
    }

    /** Soft delete: the product disappears from the public API but its row stays. */
    @Operation(summary = "Delete a product (soft delete)", security = @SecurityRequirement(name = OpenApiConfig.BEARER),
            description = "Sets active=false and keeps the row. Deleting twice is fine.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such product", content = @Content(mediaType = "application/problem+json"))
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        products.deactivate(id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Restore a deleted product", security = @SecurityRequirement(name = OpenApiConfig.BEARER), description = "Sets active=true again.")
    @ApiResponse(responseCode = "200", description = "Restored")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an ADMIN", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such product", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/restore")
    public AdminProductResponse restore(@PathVariable Long id) {
        return AdminProductResponse.from(products.restore(id));
    }
}
