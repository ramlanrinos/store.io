package io.store.order.order;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import io.store.order.client.ReservedLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

/** A customer's order (ADR-0008). Money is LKR, computed with BigDecimal from the snapshot lines. */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The user id from Auth (a UUID, stored as CHAR(36) like in Auth). */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "customer_id", nullable = false, length = 36, updatable = false)
    private UUID customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total = BigDecimal.ZERO.setScale(2);

    /** Declined attempts so far; the next attempt is this plus 1. */
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    /** The latest payment in Payment (null until an attempt is accepted). */
    @Column(name = "payment_id")
    private Long paymentId;

    /** True while an attempt is PENDING (a DELAYED payment that has not finished). */
    @Column(name = "payment_pending", nullable = false)
    private boolean paymentPending;

    /** True once a refund of this order has started (ADR-0010): the order can no longer move forward. */
    @Column(name = "refund_claimed", nullable = false)
    private boolean refundClaimed;

    /** The caller's Idempotency-Key for checkout (null on orders from before M5). Unique per customer. */
    @Column(name = "idempotency_key", length = 64, updatable = false)
    private String idempotencyKey;

    /** SHA-256 of the checkout request (the delivery address), to tell a replay from a different request. */
    @Column(name = "request_hash", length = 64, updatable = false)
    private String requestHash;

    @Column(name = "shipping_name", nullable = false, length = 100)
    private String shippingName;

    @Column(name = "shipping_line1", nullable = false, length = 150)
    private String shippingLine1;

    @Column(name = "shipping_line2", length = 150)
    private String shippingLine2;

    @Column(name = "shipping_city", nullable = false, length = 80)
    private String shippingCity;

    @Column(name = "shipping_phone", nullable = false, length = 20)
    private String shippingPhone;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    @OrderBy("id ASC")
    private List<OrderItem> items = new ArrayList<>();

    protected Order() {
        // required by JPA
    }

    /** A new order that checkout has just started: PENDING, no lines yet, total 0.00. */
    static Order pending(UUID customerId, ShippingAddress address, String idempotencyKey, String requestHash) {
        Order order = new Order();
        order.customerId = customerId;
        order.idempotencyKey = idempotencyKey;
        order.requestHash = requestHash;
        order.status = OrderStatus.PENDING;
        order.shippingName = address.name();
        order.shippingLine1 = address.line1();
        order.shippingLine2 = address.line2();
        order.shippingCity = address.city();
        order.shippingPhone = address.phone();
        return order;
    }

    /** Takes the reserved lines (with Catalog's name and price) as the snapshot, computes the total, waits for payment. */
    void reserve(List<ReservedLine> lines) {
        BigDecimal sum = BigDecimal.ZERO;
        for (ReservedLine line : lines) {
            OrderItem item = new OrderItem(this, line.productId(), line.name(), line.unitPrice(), line.quantity());
            items.add(item);
            sum = sum.add(item.lineTotal());
        }
        this.total = sum.setScale(2, RoundingMode.HALF_UP);
        OrderStatus.PENDING.requireMoveTo(OrderStatus.PENDING_PAYMENT);
        this.status = OrderStatus.PENDING_PAYMENT;
    }

    public Long getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public int getFailedAttempts() {
        return failedAttempts;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Long getPaymentId() {
        return paymentId;
    }

    public boolean isRefundClaimed() {
        return refundClaimed;
    }

    public boolean isPaymentPending() {
        return paymentPending;
    }

    public ShippingAddress shippingAddress() {
        return new ShippingAddress(shippingName, shippingLine1, shippingLine2, shippingCity, shippingPhone);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<OrderItem> getItems() {
        return items;
    }
}
