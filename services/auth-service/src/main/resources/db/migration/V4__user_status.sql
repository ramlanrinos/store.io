-- Account status (ADR-0010). A LOCKED user cannot log in or refresh a token. Existing users stay ACTIVE.
ALTER TABLE users
    ADD COLUMN status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    ADD CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'LOCKED'));

-- The admin user list is newest first.
CREATE INDEX ix_users_created_at ON users (created_at);
