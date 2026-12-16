package io.store.catalog.product;

import java.math.BigDecimal;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.catalog.category.Category;
import io.store.catalog.category.CategoryNotFoundException;
import io.store.catalog.category.CategoryRepository;

@Service
public class ProductService {

    public static final int MAX_PAGE_SIZE = 50;

    /** The only fields a client may sort by. The client's word is mapped here, never passed to the database. */
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "price", "price",
            "name", "name",
            "createdAt", "createdAt");

    private final ProductRepository products;
    private final CategoryRepository categories;

    public ProductService(ProductRepository products, CategoryRepository categories) {
        this.products = products;
        this.categories = categories;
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

    @Transactional
    public Product create(ProductCommand command) {
        Category category = findCategory(command.categoryId());
        Product product = Product.create(category, command.name().trim(), command.description().trim(),
                command.price(), command.stockQuantity(), blankToNull(command.imageUrl()),
                command.active() == null || command.active());
        return products.save(product);
    }

    /** Replaces every editable field. An omitted {@code active} keeps the current value. */
    @Transactional
    public Product update(Long id, ProductCommand command) {
        Product product = getForAdmin(id);
        product.apply(findCategory(command.categoryId()), command.name().trim(), command.description().trim(),
                command.price(), command.stockQuantity(), blankToNull(command.imageUrl()));
        if (command.active() != null) {
            product.setActive(command.active());
        }
        return product;
    }

    /** Soft delete: the row stays so later orders can still refer to it. Deleting twice is not an error. */
    @Transactional
    public void deactivate(Long id) {
        getForAdmin(id).setActive(false);
    }

    @Transactional
    public Product restore(Long id) {
        Product product = getForAdmin(id);
        product.setActive(true);
        return product;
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
