package io.store.catalog.product;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.domain.Specification;

public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    /** Loads the category in the same query, so a page does not trigger one extra query per product. */
    @Override
    @EntityGraph(attributePaths = "category")
    Page<Product> findAll(Specification<Product> spec, Pageable pageable);

    @EntityGraph(attributePaths = "category")
    Optional<Product> findByIdAndActiveTrue(Long id);

    /**
     * Takes stock in ONE statement: the check ("is there enough?") and the change happen together inside the
     * database, so two buyers of the last unit cannot both succeed (ADR-0008). Returns 1 if the stock was taken,
     * 0 if the product is missing, inactive or has too little stock. Run it inside a transaction.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Product p set p.stockQuantity = p.stockQuantity - :quantity "
            + "where p.id = :id and p.active = true and p.stockQuantity >= :quantity")
    int decreaseStock(@Param("id") long id, @Param("quantity") int quantity);

    /** Gives stock back. No "active" condition: a product deactivated meanwhile still gets its stock back. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Product p set p.stockQuantity = p.stockQuantity + :quantity where p.id = :id")
    int increaseStock(@Param("id") long id, @Param("quantity") int quantity);

    /** Admin lookup: active or not. */
    @EntityGraph(attributePaths = "category")
    Optional<Product> findWithCategoryById(Long id);

    /** Active products with at most {@code threshold} in stock, for the admin low-stock list. */
    @EntityGraph(attributePaths = "category")
    Page<Product> findByActiveTrueAndStockQuantityLessThanEqual(int threshold, Pageable pageable);
}
