-- The admin dashboard summary (ADR-0010) counts and sums orders per status, for all time or since a date.
-- A covering index means MySQL answers it from the index alone, without reading the order rows.
CREATE INDEX idx_orders_status_created_total ON orders (status, created_at, total);
