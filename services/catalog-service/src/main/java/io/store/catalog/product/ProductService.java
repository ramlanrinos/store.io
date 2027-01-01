package io.store.catalog.product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.catalog.audit.AuditAction;
import io.store.catalog.audit.AuditLog;
import io.store.catalog.category.Category;
import io.store.catalog.category.CategoryNotFoundException;
import io.store.catalog.category.CategoryRepository;

@Service
public class ProductService {

    public static final int MAX_PAGE_SIZE = 50;
    public static final int MAX_LOW_STOCK_THRESHOLD = 1000;
    private static final String TARGET = "PRODUCT";

    /** The only fields a client may sort by. The client's word is mapped here, never passed to the database. */
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "price", "price",
            "name", "name",
            "createdAt", "createdAt");

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final AuditLog audit;

    public ProductService(ProductRepository products, CategoryRepository categories, AuditLog audit) {
        this.products = products;
        this.categories = categories;
        this.audit = audit;
    }

    /** The public list: active products only. */
    @Transactional(readOnly = true)
    public Page<Product> list(ProductQuery query, int page, int size, String sort) {
        return search(ProductSpecifications.isActive(), query, page, size, sort);
    }

    /** The admin list: every product, or only the active / inactive ones when {@code active} is given. */
    @Transactional(readOnly = true)
    public Page<Product> listForAdmin(ProductQuery query, Boolean active, int page, int size, String sort) {
        Specification<Product> base = active == null
                ? (root, q, cb) -> cb.conjunction()
                : ProductSpecifications.hasActive(active);
        return search(base, query, page, size, sort);
    }

    private Page<Product> search(Specification<Product> base, ProductQuery query, int page, int size, String sort) {
        if (query.minPrice() != null && query.maxPrice() != null
                && query.minPrice().compareTo(query.maxPrice()) > 0) {
            throw new InvalidQueryException("minPrice must not be greater than maxPrice.");
        }

        Specification<Product> spec = base;
        if (query.text() != null && !query.text().isBlank()) {
            spec = spec.and(ProductSpecifications.nameContains(query.text().trim()));
        }
        if (query.ids() != null) {
            spec = spec.and(ProductSpecifications.idIn(query.ids()));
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

    /** Admin lookup: finds the product whether it is active or not. */
    @Transactional(readOnly = true)
    public Product getForAdmin(Long id) {
        return products.findWithCategoryById(id).orElseThrow(() -> new ProductNotFoundException(id));
    }

    /** Creates a product and logs it in the same transaction (ADR-0010). */
    @Transactional
    public Product create(UUID adminId, ProductCommand command) {
        Category category = findCategory(command.categoryId());
        Product product = Product.create(category, command.name().trim(), command.description().trim(),
                command.price(), command.stockQuantity(), blankToNull(command.imageUrl()),
                command.active() == null || command.active());
        Product saved = products.save(product);
        audit.record(adminId, AuditAction.PRODUCT_CREATED, TARGET, String.valueOf(saved.getId()),
                "name: " + saved.getName() + "; price: " + saved.getPrice() + "; stock: " + saved.getStockQuantity()
                        + "; active: " + saved.isActive());
        return saved;
    }

    /**
     * Replaces every editable field. An omitted {@code active} keeps the current value. Logged as one
     * PRODUCT_UPDATED, but only if something really changed; the details name what changed.
     */
    @Transactional
    public Product update(UUID adminId, Long id, ProductCommand command) {
        Product product = getForAdmin(id);
        Category category = findCategory(command.categoryId());
        List<String> changes = new ArrayList<>();
        String name = command.name().trim();
        String description = command.description().trim();
        String imageUrl = blankToNull(command.imageUrl());
        if (!product.getName().equals(name)) {
            changes.add("name changed");
        }
        if (!product.getDescription().equals(description)) {
            changes.add("description changed");
        }
        if (!product.getCategory().getId().equals(category.getId())) {
            changes.add("category: " + product.getCategory().getId() + " -> " + category.getId());
        }
        if (product.getPrice().compareTo(command.price()) != 0) {
            changes.add("price: " + product.getPrice() + " -> " + command.price());
        }
        if (product.getStockQuantity() != command.stockQuantity()) {
            changes.add("stock: " + product.getStockQuantity() + " -> " + command.stockQuantity());
        }
        if (!Objects.equals(product.getImageUrl(), imageUrl)) {
            changes.add("image changed");
        }
        product.apply(category, name, description, command.price(), command.stockQuantity(), imageUrl);
        if (command.active() != null && command.active() != product.isActive()) {
            changes.add("active: " + product.isActive() + " -> " + command.active());
            product.setActive(command.active());
        }
        if (!changes.isEmpty()) {
            audit.record(adminId, AuditAction.PRODUCT_UPDATED, TARGET, String.valueOf(id), String.join("; ", changes));
        }
        return product;
    }

    /** Soft delete: the row stays so later orders can still refer to it. Deleting twice is not an error and not logged. */
    @Transactional
    public void deactivate(UUID adminId, Long id) {
        Product product = getForAdmin(id);
        if (product.isActive()) {
            product.setActive(false);
            audit.record(adminId, AuditAction.PRODUCT_DELETED, TARGET, String.valueOf(id), "active: true -> false");
        }
    }

    @Transactional
    public Product restore(UUID adminId, Long id) {
        Product product = getForAdmin(id);
        if (!product.isActive()) {
            product.setActive(true);
            audit.record(adminId, AuditAction.PRODUCT_RESTORED, TARGET, String.valueOf(id), "active: false -> true");
        }
        return product;
    }

    /**
     * Active products with at most {@code threshold} in stock, lowest first (ties by id). The threshold is capped
     * at {@link #MAX_LOW_STOCK_THRESHOLD} and the page size at {@link #MAX_PAGE_SIZE}, like the other lists.
     */
    @Transactional(readOnly = true)
    public Page<Product> lowStock(int threshold, int page, int size) {
        int cappedThreshold = Math.min(threshold, MAX_LOW_STOCK_THRESHOLD);
        int cappedSize = Math.min(size, MAX_PAGE_SIZE);
        Sort sort = Sort.by(Sort.Direction.ASC, "stockQuantity").and(Sort.by(Sort.Direction.ASC, "id"));
        return products.findByActiveTrueAndStockQuantityLessThanEqual(cappedThreshold,
                PageRequest.of(page, cappedSize, sort));
    }

    private Category findCategory(Long id) {
        return categories.findById(id).orElseThrow(() -> new CategoryNotFoundException(id));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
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
