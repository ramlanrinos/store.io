package io.store.cart.cart;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    List<CartItem> findByCustomerIdOrderByIdAsc(UUID customerId);

    Optional<CartItem> findByCustomerIdAndProductId(UUID customerId, long productId);

    boolean existsByCustomerIdAndProductId(UUID customerId, long productId);

    long countByCustomerId(UUID customerId);

    /**
     * Adds a line, or adds to the quantity of the existing one (never above {@code max}), in ONE statement. Two
     * requests adding the same product at the same moment cannot create two lines or lose an increase.
     * The customer id is passed as text because a native query would bind a UUID as 16 bytes, not as CHAR(36).
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = "INSERT INTO cart_items (customer_id, product_id, quantity) "
            + "VALUES (:customerId, :productId, :quantity) AS new "
            + "ON DUPLICATE KEY UPDATE quantity = LEAST(:max, cart_items.quantity + new.quantity)")
    int addOrIncrease(@Param("customerId") String customerId, @Param("productId") long productId,
            @Param("quantity") int quantity, @Param("max") int max);

    @Transactional
    @Modifying
    int deleteByCustomerIdAndProductId(UUID customerId, long productId);

    @Transactional
    @Modifying
    int deleteByCustomerId(UUID customerId);
}
