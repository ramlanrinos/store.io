-- M5: payments and their transaction records (see ADR-0009). This is a SIMULATED gateway: there is no card
-- column anywhere, on purpose. order_id belongs to the Order service and customer_id is the user id from Auth
-- (a UUID, the token's subject). Both belong to other services, so they are not foreign keys.

CREATE TABLE payments (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id         BIGINT        NOT NULL,
    customer_id      CHAR(36)      NOT NULL,
    -- LKR, computed by Order from its own stored total. Never taken from the browser.
    amount           DECIMAL(12,2) NOT NULL,
    currency         CHAR(3)       NOT NULL DEFAULT 'LKR',
    -- The demo scenario that decides the outcome: SUCCESS, DECLINED or DELAYED.
    scenario         VARCHAR(20)   NOT NULL,
    status           VARCHAR(20)   NOT NULL,
    -- The caller's Idempotency-Key. The same key can only ever create one payment (unique below).
    idempotency_key  VARCHAR(64)   NOT NULL,
    -- SHA-256 of order, customer, amount and scenario: tells "the same request again" from "a different request
    -- that reuses the key".
    request_hash     CHAR(64)      NOT NULL,
    -- Equals order_id while the payment is PENDING or SUCCEEDED, otherwise NULL. A UNIQUE index lets MySQL refuse
    -- a second live payment for the same order (many NULLs are allowed in a unique index).
    active_order_id  BIGINT        NULL,
    created_at       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uq_payments_active_order UNIQUE (active_order_id),
    INDEX idx_payments_order_id (order_id),
    INDEX idx_payments_customer_id (customer_id, id),
    CONSTRAINT ck_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_payments_scenario CHECK (scenario IN ('SUCCESS', 'DECLINED', 'DELAYED')),
    CONSTRAINT ck_payments_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED'))
);

-- Every charge and refund, kept as history. A CHARGE row is written with the payment; refunds come with issue #105.
CREATE TABLE transactions (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    payment_id  BIGINT        NOT NULL,
    type        VARCHAR(10)   NOT NULL,
    amount      DECIMAL(12,2) NOT NULL,
    -- PENDING, SUCCEEDED or FAILED.
    outcome     VARCHAR(20)   NOT NULL,
    created_at  TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_transactions_payment_id (payment_id, id),
    CONSTRAINT fk_transactions_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT ck_transactions_type CHECK (type IN ('CHARGE', 'REFUND')),
    CONSTRAINT ck_transactions_outcome CHECK (outcome IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_transactions_amount CHECK (amount > 0)
);
