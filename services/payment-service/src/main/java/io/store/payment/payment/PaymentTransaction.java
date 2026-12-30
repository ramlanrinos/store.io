package io.store.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of a payment's history: a charge or a refund and how it ended. */
@Entity
@Table(name = "transactions")
public class PaymentTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_id", nullable = false)
    private long paymentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private TransactionType type;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    /** PENDING, SUCCEEDED or FAILED. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus outcome;

    /** Set by MySQL (DEFAULT CURRENT_TIMESTAMP), so it is read-only here. Null on an entity that was just created. */
    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    protected PaymentTransaction() {
        // required by JPA
    }

    public PaymentTransaction(long paymentId, TransactionType type, BigDecimal amount, PaymentStatus outcome) {
        this.paymentId = paymentId;
        this.type = type;
        this.amount = amount;
        this.outcome = outcome;
    }

    public Long getId() {
        return id;
    }

    public long getPaymentId() {
        return paymentId;
    }

    public TransactionType getType() {
        return type;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public PaymentStatus getOutcome() {
        return outcome;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
