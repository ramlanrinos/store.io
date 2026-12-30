-- M5: payment states (see ADR-0009). CONFIRMED is retired: an order is either waiting for payment (stock reserved,
-- nothing paid) or PAID. Old CONFIRMED rows become PAID.
ALTER TABLE orders DROP CHECK ck_orders_status;

UPDATE orders SET status = 'PAID' WHERE status = 'CONFIRMED';

ALTER TABLE orders ADD CONSTRAINT ck_orders_status
    CHECK (status IN ('PENDING', 'PENDING_PAYMENT', 'PAID', 'FAILED', 'CANCELLED', 'REFUNDED'));

ALTER TABLE orders
    -- Declined attempts so far. The next attempt number is this plus 1 (part of the idempotency key).
    ADD COLUMN failed_attempts  INT     NOT NULL DEFAULT 0,
    -- The latest payment (Payment's id). It belongs to another service, so it is not a foreign key.
    -- NULL for old rows and until the first attempt is accepted.
    ADD COLUMN payment_id       BIGINT  NULL,
    -- TRUE while an attempt is PENDING (a DELAYED scenario that has not finished yet).
    ADD COLUMN payment_pending  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_orders_failed_attempts CHECK (failed_attempts >= 0);

-- Webhook events that were already applied. The event id is Payment's own id for the event, so a repeat is
-- recognised even after a restart.
CREATE TABLE payment_events (
    event_id     VARCHAR(100) PRIMARY KEY,
    received_at  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
