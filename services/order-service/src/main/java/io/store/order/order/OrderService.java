package io.store.order.order;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.order.client.CartClient;
import io.store.order.client.CartLine;
import io.store.order.client.DependencyUnavailableException;
import io.store.order.client.InsufficientStockException;
import io.store.order.client.PaymentClient;
import io.store.order.client.PaymentResult;
import io.store.order.client.ReservedLine;
import io.store.order.client.StockClient;
import io.store.order.client.StockItem;

/**
 * Checkout, order history and cancel (ADR-0008). Order is the boss of checkout: it reads the cart from Cart,
 * reserves stock in Catalog and keeps its own record. No database transaction is open while another service is
 * called; each database step is short and committed on its own.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orders;
    private final OrderWriter writer;
    private final CartClient cart;
    private final StockClient stock;
    private final PaymentClient payments;
    private final PaymentOutcomes outcomes;

    public OrderService(OrderRepository orders, OrderWriter writer, CartClient cart, StockClient stock,
            PaymentClient payments, PaymentOutcomes outcomes) {
        this.orders = orders;
        this.writer = writer;
        this.cart = cart;
        this.stock = stock;
        this.payments = payments;
        this.outcomes = outcomes;
    }

    /**
     * Turns the customer's cart into an order that waits for payment (PENDING_PAYMENT).
     *
     * <p>An empty cart is refused before any order row exists. If stock is short, the order is stored as
     * CANCELLED and {@link InsufficientStockException} tells which products. If Catalog fails, the order is
     * CANCELLED and we try to release in case the reservation did happen. If clearing the cart fails after the
     * stock is reserved, the order still stands.
     */
    public OrderView checkout(UUID customerId, ShippingAddress address) {
        List<CartLine> lines = cart.items(customerId);
        if (lines.isEmpty()) {
            throw new EmptyCartException();
        }
        List<StockItem> wanted = lines.stream().map(l -> new StockItem(l.productId(), l.quantity())).toList();

        Order order = writer.createPending(customerId, address);
        long orderId = order.getId();

        List<ReservedLine> reserved;
        try {
            reserved = stock.reserve(orderId, wanted);
            requireSameProducts(wanted, reserved);
        } catch (InsufficientStockException e) {
            writer.cancelPending(orderId); // Catalog reserved nothing, so there is nothing to give back
            throw e;
        } catch (RuntimeException e) {
            // Catalog may or may not have reserved before it failed: give back, best effort, and cancel.
            giveBackQuietly(orderId);
            writer.cancelPending(orderId);
            throw e;
        }

        try {
            writer.reserve(orderId, reserved);
        } catch (RuntimeException e) {
            giveBackQuietly(orderId);
            writer.cancelPending(orderId);
            throw e;
        }

        try {
            cart.clear(customerId);
        } catch (DependencyUnavailableException e) {
            log.warn("Order {} is confirmed but the cart of the customer could not be cleared: {}", orderId,
                    e.getMessage());
        }
        return get(customerId, orderId);
    }

    /** The customer's orders, newest first. Page numbers start at 0. */
    @Transactional(readOnly = true)
    public Page<OrderSummary> list(UUID customerId, int page, int size) {
        return orders.findByCustomerId(customerId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")))
                .map(OrderSummary::from);
    }

    /** One of the customer's own orders. Someone else's order is "not found". */
    @Transactional(readOnly = true)
    public OrderView get(UUID customerId, long orderId) {
        return orders.findWithItemsByIdAndCustomerId(orderId, customerId)
                .map(OrderView::from)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /**
     * One payment attempt for the customer's own order (ADR-0009). The amount is the order's own stored total. The
     * idempotency key is built from the order id and the attempt number, so a double click is a replay of the
     * same attempt in Payment, never a second charge. No database transaction is open during the call to Payment.
     * If Payment cannot be reached the order is unchanged (503) and the customer can try again.
     */
    public OrderView pay(UUID customerId, long orderId, PaymentScenario scenario) {
        Order order = orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT || order.isPaymentPending()) {
            throw new OrderNotPayableException(orderId, order.getStatus(), order.isPaymentPending());
        }
        int attempt = order.getFailedAttempts() + 1;
        PaymentResult result = payments.create(orderId, customerId, order.getTotal(), scenario,
                "order-" + orderId + "-attempt-" + attempt);
        switch (result.status()) {
            case SUCCEEDED -> outcomes.succeeded(orderId, result.id());
            case FAILED -> outcomes.declined(orderId, attempt);
            case PENDING -> outcomes.pending(orderId, result.id());
            case REFUNDED -> throw new DependencyUnavailableException("Payment",
                    "Payment answered with an unexpected status.", null);
        }
        return get(customerId, orderId);
    }

    /**
     * Cancels the customer's own order (ADR-0009).
     *
     * <ul>
     * <li>PENDING_PAYMENT with no attempt running: the order is CANCELLED and the stock goes back.</li>
     * <li>PAID: Payment is asked for the refund first, then the stock goes back and the order is REFUNDED. If any
     * call fails the answer is 503 and the order stays PAID; the refund and the release are idempotent, so the
     * customer can simply try again.</li>
     * <li>Any other state, or an attempt still running: 409.</li>
     * </ul>
     * The status change is one conditional update, so two cancels at the same moment cannot both succeed.
     */
    public OrderView cancel(UUID customerId, long orderId) {
        Order order = orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        switch (order.getStatus()) {
            case PENDING_PAYMENT -> {
                if (order.isPaymentPending()) {
                    throw new OrderNotCancellableException(orderId, order.getStatus(), true);
                }
                // The status changes first: a payment may succeed at this very moment, and then the order must
                // keep its stock. If Catalog fails afterwards the stock stays reserved until clean-up (M7).
                if (!writer.cancelUnpaid(orderId)) {
                    throw new OrderNotCancellableException(orderId, currentStatus(orderId), false);
                }
                giveBackQuietly(orderId);
            }
            case PAID -> {
                if (order.getPaymentId() != null) { // old rows from before M5 were never charged
                    payments.refund(order.getPaymentId());
                }
                stock.release(orderId);
                if (!writer.markRefunded(orderId)) {
                    throw new OrderNotCancellableException(orderId, currentStatus(orderId), false);
                }
            }
            default -> throw new OrderNotCancellableException(orderId, order.getStatus(), false);
        }
        return get(customerId, orderId);
    }

    private OrderStatus currentStatus(long orderId) {
        return orders.findById(orderId).map(Order::getStatus).orElse(OrderStatus.CANCELLED);
    }

    /** Catalog must answer for exactly the products we asked for; anything else is not trusted. */
    private static void requireSameProducts(List<StockItem> wanted, List<ReservedLine> reserved) {
        Set<Long> asked = wanted.stream().map(StockItem::productId).collect(Collectors.toSet());
        Set<Long> got = reserved.stream().map(ReservedLine::productId).collect(Collectors.toSet());
        if (reserved.size() != wanted.size() || !asked.equals(got)) {
            throw new DependencyUnavailableException("Catalog", "Catalog reserved different products than asked.",
                    null);
        }
    }

    private void giveBackQuietly(long orderId) {
        try {
            stock.release(orderId);
        } catch (RuntimeException e) {
            log.warn("Could not release the stock of order {}; it stays reserved until clean-up (M7): {}", orderId,
                    e.getMessage());
        }
    }
}
