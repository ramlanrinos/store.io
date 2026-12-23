package io.store.cart.cart;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.cart.catalog.CatalogClient;
import io.store.cart.catalog.CatalogProduct;

/**
 * The customer's cart (ADR-0008). It stores product ids and quantities only. Names, prices and stock are read
 * from Catalog whenever the cart is shown, and totals are computed here with BigDecimal, never in the browser.
 */
@Service
public class CartService {

    public static final int MAX_QUANTITY = 10;
    public static final int MAX_PRODUCTS = 50;

    private final CartItemRepository items;
    private final CatalogClient catalog;

    public CartService(CartItemRepository items, CatalogClient catalog) {
        this.items = items;
        this.catalog = catalog;
    }

    /**
     * Adds a product, or adds to the quantity of the line that is already there (capped at 10, not an error).
     * Catalog is asked first, outside any database transaction, so a slow Catalog never holds a connection.
     */
    public CartItem add(UUID customerId, long productId, int quantity) {
        catalog.findProduct(productId).orElseThrow(() -> new ProductNotAvailableException(productId));
        if (!items.existsByCustomerIdAndProductId(customerId, productId)
                && items.countByCustomerId(customerId) >= MAX_PRODUCTS) {
            throw new CartFullException(MAX_PRODUCTS);
        }
        items.addOrIncrease(customerId.toString(), productId, quantity, MAX_QUANTITY);
        return items.findByCustomerIdAndProductId(customerId, productId).orElseThrow();
    }

    @Transactional
    public CartItem setQuantity(UUID customerId, long productId, int quantity) {
        CartItem item = items.findByCustomerIdAndProductId(customerId, productId)
                .orElseThrow(() -> new CartItemNotFoundException(productId));
        item.setQuantity(quantity);
        return item;
    }

    /** Removing a product that is not in the cart is not an error. */
    public void remove(UUID customerId, long productId) {
        items.deleteByCustomerIdAndProductId(customerId, productId);
    }

    public void clear(UUID customerId) {
        items.deleteByCustomerId(customerId);
    }

    /** The raw items, for the Order service. No prices: Order takes them from Catalog when it reserves stock. */
    @Transactional(readOnly = true)
    public List<CartItem> itemsOf(UUID customerId) {
        return items.findByCustomerIdOrderByIdAsc(customerId);
    }

    public CartView view(UUID customerId) {
        List<CartItem> cartItems = itemsOf(customerId);
        if (cartItems.isEmpty()) {
            return new CartView(List.of(), money(BigDecimal.ZERO), 0);
        }
        Map<Long, CatalogProduct> products = catalog.findProducts(cartItems.stream().map(CartItem::getProductId).toList());

        BigDecimal total = BigDecimal.ZERO;
        int count = 0;
        List<CartLine> lines = new java.util.ArrayList<>();
        for (CartItem item : cartItems) {
            CatalogProduct product = products.get(item.getProductId());
            if (product == null) {
                lines.add(new CartLine(item.getProductId(), null, null, item.getQuantity(), null, null, null, false));
                continue;
            }
            BigDecimal unitPrice = money(product.price());
            BigDecimal lineTotal = money(unitPrice.multiply(BigDecimal.valueOf(item.getQuantity())));
            lines.add(new CartLine(item.getProductId(), product.name(), unitPrice, item.getQuantity(), lineTotal,
                    product.stockQuantity(), product.imageUrl(), true));
            total = total.add(lineTotal);
            count += item.getQuantity();
        }
        return new CartView(lines, money(total), count);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
