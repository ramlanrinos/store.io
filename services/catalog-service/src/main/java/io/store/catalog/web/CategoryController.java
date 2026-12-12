package io.store.catalog.web;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.store.catalog.category.CategoryService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Categories", description = "Public: the product categories")
@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private final CategoryService categories;

    public CategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @Operation(summary = "List the categories", description = "The small fixed list (5 categories), not paged.")
    @ApiResponse(responseCode = "200", description = "All categories")
    @GetMapping
    public List<CategoryResponse> list() {
        return categories.listAll().stream().map(CategoryResponse::from).toList();
    }
}
