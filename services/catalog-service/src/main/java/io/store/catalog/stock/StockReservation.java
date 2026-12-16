package io.store.catalog.stock;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Stock taken for one product of one order (ADR-0008). Rows are inserted by a reservation and deleted by a release. */
@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @EmbeddedId
    private Key id;

    @Column(nullable = false)
    private int quantity;

    protected StockReservation() {
        // required by JPA
    }

    public StockReservation(long orderId, long productId, int quantity) {
        this.id = new Key(orderId, productId);
        this.quantity = quantity;
    }

    public long getOrderId() {
        return id.orderId;
    }

    public long getProductId() {
        return id.productId;
    }

    public int getQuantity() {
        return quantity;
    }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "order_id", nullable = false)
        private long orderId;

        @Column(name = "product_id", nullable = false)
        private long productId;

        protected Key() {
            // required by JPA
        }

        public Key(long orderId, long productId) {
            this.orderId = orderId;
            this.productId = productId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && orderId == key.orderId && productId == key.productId;
        }

        @Override
        public int hashCode() {
            return Objects.hash(orderId, productId);
        }
    }
}
