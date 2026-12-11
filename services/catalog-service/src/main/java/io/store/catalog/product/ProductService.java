package io.store.catalog.product;

import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    public static final int MAX_PAGE_SIZE = 50;

    /** The only fields a client may sort by. The client's word is mapped here, never passed to the database. */
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "price", "price",
            "name", "name",
            "createdAt", "createdAt");

    private final ProductRepository products;

    public ProductService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true)
    public Page<Product> list(ProductQuery query, int page, int size, String sort) {
        if (query.minPrice() != null && query.maxPrice() != null
                && query.minPrice().compareTo(query.maxPrice()) > 0) {
            throw new InvalidQueryException("minPrice must not be greater than maxPrice.");
        }

        Specification<Product> spec = ProductSpecifications.isActive();
        if (query.text() != null && !query.text().isBlank()) {
            spec = spec.and(ProductSpecifications.nameContains(query.text().trim()));
        }
        if (query.categoryId() != null) {
            spec = spec.and(ProductSpecifications.inCategory(query.categoryId()));
        }
        if (query.minPrice() != null) {
            spec = spec.and(ProductSpecifications.priceAtLeast(query.minPrice()));
        }
        if (query.maxPrice() != null) {
            spec = spec.and(ProductSpecifications.priceAtMost(query.maxPrice()));
        }

        // A size above the limit is capped, not an error, so a list can never return everything at once.
        int cappedSize = Math.min(size, MAX_PAGE_SIZE);
        return products.findAll(spec, PageRequest.of(page, cappedSize, parseSort(sort)));
    }

    @Transactional(readOnly = true)
    public Product get(Long id) {
        return products.findByIdAndActiveTrue(id).orElseThrow(() -> new ProductNotFoundException(id));
    }

    /** "price,asc" or "name,desc". The id is always added last so products with equal values keep a stable order. */
    static Sort parseSort(String sort) {
        String[] parts = sort.split(",", -1);
        String field = SORT_FIELDS.get(parts[0].trim());
        if (field == null || parts.length > 2) {
            throw new InvalidQueryException("sort must be one of: price, name, createdAt (for example price,asc).");
        }
        Sort.Direction direction = Sort.Direction.ASC;
        if (parts.length == 2) {
            String word = parts[1].trim();
            if (word.equalsIgnoreCase("desc")) {
                direction = Sort.Direction.DESC;
            } else if (!word.equalsIgnoreCase("asc")) {
                throw new InvalidQueryException("The sort direction must be asc or desc.");
            }
        }
        return Sort.by(direction, field).and(Sort.by(Sort.Direction.ASC, "id"));
    }
}
