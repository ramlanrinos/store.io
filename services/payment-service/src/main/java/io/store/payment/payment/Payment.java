package io.store.payment.payment;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One payment attempt for an order. Simulated: no card data exists in this class or in the table. */
@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private long orderId;

    /** The user id from Auth (a UUID, stored as CHAR(36) like in Auth). */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "customer_id", nullable = false, length = 36)
    private UUID customerId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, columnDefinition = "CHAR(3)")
    private String currency = "LKR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Scenario scenario;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(name = "idempotency_key", nullable = false, length = 64, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64, updatable = false, columnDefinition = "CHAR(64)")
    private String requestHash;

    /** order_id while the payment is live (PENDING or SUCCEEDED), otherwise null. See V2__payments.sql. */
    @Column(name = "active_order_id")
    private Long activeOrderId;

    protected Payment() {
        // required by JPA
    }

    public Payment(long orderId, UUID customerId, BigDecimal amount, Scenario scenario, PaymentStatus status,
            String idempotencyKey, String requestHash) {
        this.orderId = orderId;
        this.customerId = customerId;
        this.amount = amount;
        this.scenario = scenario;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        setStatus(status);
    }

    /** Changes the status and keeps active_order_id in step with it. */
    public void setStatus(PaymentStatus status) {
        this.status = status;
        this.activeOrderId = status.isLive() ? orderId : null;
    }

    public Long getId() {
        return id;
    }

    public long getOrderId() {
        return orderId;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public Scenario getScenario() {
        return scenario;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }
}
