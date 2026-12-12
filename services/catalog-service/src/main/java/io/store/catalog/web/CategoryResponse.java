package io.store.catalog.web;

import io.store.catalog.category.Category;

public record CategoryResponse(Long id, String name, String slug) {

    static CategoryResponse from(Category category) {
        return new CategoryResponse(category.getId(), category.getName(), category.getSlug());
    }
}
