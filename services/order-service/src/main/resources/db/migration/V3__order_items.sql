-- M4: the lines of an order, with a price snapshot (ADR-0008). Name and unit price are copied from Catalog at the
-- moment the stock is reserved, so a later price change never alters an old order.
-- order_id is a real foreign key (same database). product_id is Catalog's id, so it is not one.

CREATE TABLE order_items (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id      BIGINT        NOT NULL,
    product_id    BIGINT        NOT NULL,
    product_name  VARCHAR(160)  NOT NULL,
    unit_price    DECIMAL(12,2) NOT NULL,
    quantity      INT           NOT NULL,
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id),
    -- One line per product in an order.
    CONSTRAINT uq_order_items_order_product UNIQUE (order_id, product_id),
    CONSTRAINT ck_order_items_price CHECK (unit_price >= 0),
    CONSTRAINT ck_order_items_quantity CHECK (quantity >= 1)
);
