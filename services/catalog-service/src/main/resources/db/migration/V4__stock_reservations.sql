-- M4: stock that Order has taken for an order (see ADR-0008).
-- One row per product in the order. The primary key makes "reserve" safe to repeat for the same order,
-- and the rows tell us what to give back when the order is cancelled.
-- order_id is the id of Order's own row. It is not a foreign key: it lives in another service's database.

CREATE TABLE stock_reservations (
    order_id    BIGINT       NOT NULL,
    product_id  BIGINT       NOT NULL,
    quantity    INT          NOT NULL,
    created_at  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (order_id, product_id),
    CONSTRAINT fk_stock_reservations_product FOREIGN KEY (product_id) REFERENCES products (id),
    -- The database refuses a zero or negative reservation even if a bug skips the validation.
    CONSTRAINT ck_stock_reservations_quantity CHECK (quantity > 0)
);
