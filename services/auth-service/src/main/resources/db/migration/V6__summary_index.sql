-- The admin dashboard summary (ADR-0010) counts customers by status and by registration date.
-- A covering index means MySQL answers it from the index alone, without reading the user rows.
CREATE INDEX ix_users_role_status_created ON users (role, status, created_at);
