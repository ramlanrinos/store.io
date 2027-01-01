-- M5 (#110): checkout is idempotent. The caller's Idempotency-Key and a hash of the request are stored on the order.
-- The same customer and key can only ever create one order (unique below). Keys are scoped per customer, so one
-- customer's key can never collide with, or reveal, another's. Old orders have no key (NULL; MySQL allows many NULLs
-- in a unique index).

ALTER TABLE orders
    ADD COLUMN idempotency_key VARCHAR(64) NULL,
    ADD COLUMN request_hash    CHAR(64)    NULL,
    ADD CONSTRAINT uq_orders_customer_idempotency_key UNIQUE (customer_id, idempotency_key);
