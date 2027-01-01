-- M6: fulfilment states (ADR-0010). A paid order moves PAID -> PROCESSING -> SHIPPED -> DELIVERED. Existing orders are
-- unchanged: the CHECK constraint is only widened.
ALTER TABLE orders DROP CHECK ck_orders_status;

ALTER TABLE orders ADD CONSTRAINT ck_orders_status
    CHECK (status IN ('PENDING', 'PENDING_PAYMENT', 'PAID', 'PROCESSING', 'SHIPPED', 'DELIVERED', 'FAILED',
                      'CANCELLED', 'REFUNDED'));

-- TRUE once a refund of a PAID or PROCESSING order has started. An order with a refund in progress cannot move
-- forward, so a parcel cannot be shipped for money that is being given back. It stays TRUE if the refund call fails
-- (the money state is then unknown); the refund is retried until it finishes.
ALTER TABLE orders ADD COLUMN refund_claimed BOOLEAN NOT NULL DEFAULT FALSE;

-- The admin list filters by status and shows the newest first.
CREATE INDEX idx_orders_status ON orders (status, id);
