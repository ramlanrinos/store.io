package io.store.catalog.stock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.catalog.product.InvalidQueryException;
import io.store.catalog.product.Product;
import io.store.catalog.product.ProductRepository;

/**
 * Takes stock for an order and gives it back (ADR-0008). This is the only place stock is changed by a purchase.
 * The check and the decrease are one SQL statement per product, so the last unit cannot be sold twice.
 */
@Service
public class StockReservationService {

    private final ProductRepository products;
    private final StockReservationRepository reservations;

    public StockReservationService(ProductRepository products, StockReservationRepository reservations) {
        this.products = products;
        this.reservations = reservations;
    }

    /**
     * All or nothing. If any item is short, nothing is taken and the exception lists every short item.
     * Calling again for the same order with the same items changes nothing and returns the existing reservation.
     */
    @Transactional
    public Reservation reserve(long orderId, List<StockItem> requested) {
        List<StockItem> items = sortedWithoutDuplicates(requested);

        List<StockReservation> existing = reservations.findByOrderId(orderId);
        if (!existing.isEmpty()) {
            if (!sameItems(existing, items)) {
                throw new ReservationConflictException(
                        "Order " + orderId + " already has a reservation with different items.");
            }
            return new Reservation(orderId, describe(items), false);
        }

        // Items go in product-id order, so two orders buying the same products never wait on each other in a circle.
        List<ShortItem> shortItems = new ArrayList<>();
        for (StockItem item : items) {
            if (products.decreaseStock(item.productId(), item.quantity()) == 0) {
                shortItems.add(explainShortage(item));
            }
        }
        if (!shortItems.isEmpty()) {
            throw new InsufficientStockException(shortItems); // rolls back the decreases above
        }

        try {
            reservations.saveAllAndFlush(items.stream()
                    .map(i -> new StockReservation(orderId, i.productId(), i.quantity()))
                    .toList());
        } catch (DataIntegrityViolationException e) {
            // Another request reserved this order at the same moment. Rolling back leaves the stock correct.
            throw new ReservationConflictException("Order " + orderId + " is already being reserved.");
        }
        return new Reservation(orderId, describe(items), true);
    }

    /** Gives the reserved stock back and forgets the reservation. An unknown or already released order is a no-op. */
    @Transactional
    public void release(long orderId) {
        for (StockReservation reservation : reservations.lockByOrderId(orderId)) {
            products.increaseStock(reservation.getProductId(), reservation.getQuantity());
        }
        reservations.deleteByOrderId(orderId);
    }

    private static List<StockItem> sortedWithoutDuplicates(List<StockItem> requested) {
        Set<Long> seen = new HashSet<>();
        for (StockItem item : requested) {
            if (!seen.add(item.productId())) {
                throw new InvalidQueryException("Product " + item.productId() + " appears more than once.");
            }
        }
        return requested.stream().sorted(Comparator.comparingLong(StockItem::productId)).toList();
    }

    private static boolean sameItems(List<StockReservation> existing, List<StockItem> items) {
        Map<Long, Integer> saved = existing.stream()
                .collect(Collectors.toMap(StockReservation::getProductId, StockReservation::getQuantity));
        Map<Long, Integer> asked = new HashMap<>();
        items.forEach(i -> asked.put(i.productId(), i.quantity()));
        return saved.equals(asked);
    }

    private ShortItem explainShortage(StockItem item) {
        return products.findById(item.productId())
                .map(product -> product.isActive()
                        ? new ShortItem(item.productId(), item.quantity(), product.getStockQuantity(),
                                ShortItem.Reason.INSUFFICIENT_STOCK)
                        : new ShortItem(item.productId(), item.quantity(), 0, ShortItem.Reason.INACTIVE))
                .orElseGet(() -> new ShortItem(item.productId(), item.quantity(), 0, ShortItem.Reason.NOT_FOUND));
    }

    /** Adds the product's name and price. The rows were just locked by the decrease, so they cannot change under us. */
    private List<ReservedItem> describe(List<StockItem> items) {
        Map<Long, Product> byId = products.findAllById(items.stream().map(StockItem::productId).toList()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        return items.stream()
                .map(i -> {
                    Product p = byId.get(i.productId());
                    return new ReservedItem(i.productId(), p.getName(), p.getPrice(), i.quantity());
                })
                .toList();
    }
}
