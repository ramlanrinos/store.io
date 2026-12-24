-- M4: orders (see ADR-0008). The id is a number because Catalog's stock reservation is keyed by it.
-- customer_id is the user id from Auth (a UUID, the token's subject). It belongs to another service,
-- so it is not a foreign key.

CREATE TABLE orders (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_id     CHAR(36)      NOT NULL,
    -- PENDING while checkout runs, then CONFIRMED or CANCELLED. Payment states arrive in M5.
    status          VARCHAR(20)   NOT NULL,
    -- Computed by Order with BigDecimal from the snapshot lines (LKR). 0.00 until the stock is reserved.
    total           DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    shipping_name   VARCHAR(100)  NOT NULL,
    shipping_line1  VARCHAR(150)  NOT NULL,
    shipping_line2  VARCHAR(150)  NULL,
    shipping_city   VARCHAR(80)   NOT NULL,
    shipping_phone  VARCHAR(20)   NOT NULL,
    created_at      TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    -- "My orders, newest first" is the main list query.
    INDEX idx_orders_customer_id (customer_id, id),
    CONSTRAINT ck_orders_status CHECK (status IN ('PENDING', 'CONFIRMED', 'CANCELLED')),
    CONSTRAINT ck_orders_total CHECK (total >= 0)
);
