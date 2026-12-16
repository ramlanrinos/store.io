package io.store.catalog.web;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.store.catalog.product.ProductQuery;
import io.store.catalog.product.ProductService;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;


@Tag(name = "Products", description = "Public: browse and search the active products")
/** Public, read-only product API (ADR-0007). Pages start at 0; size is capped at 50. */
@RestController
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductService products;

    public ProductController(ProductService products) {
        this.products = products;
    }

    @Operation(summary = "List and search active products",
            description = "Paged (pages start at 0, size is capped at 50). Sort is price, name or createdAt, then asc or desc. "
                    + "ids=1,2,3 (at most 50) returns only those products, if they are active; pass size=50 to get them all.")
    @ApiResponse(responseCode = "200", description = "A page of active products")
    @ApiResponse(responseCode = "400", description = "A bad parameter", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public PageResponse<ProductResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) int size,
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) @DecimalMin("0") BigDecimal minPrice,
            @RequestParam(required = false) @DecimalMin("0") BigDecimal maxPrice,
            @RequestParam(required = false) @Size(max = 50) List<Long> ids,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        ProductQuery query = new ProductQuery(q, categoryId, minPrice, maxPrice, ids);
        return PageResponse.from(products.list(query, page, size, sort), ProductResponse::from);
    }

    @Operation(summary = "Get one active product")
    @ApiResponse(responseCode = "200", description = "The product")
    @ApiResponse(responseCode = "404", description = "No such active product", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public ProductResponse get(@PathVariable Long id) {
        return ProductResponse.from(products.get(id));
    }
}
