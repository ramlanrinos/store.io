-- Users of store.io. One user has exactly one role (CUSTOMER or ADMIN).
-- id is an application-generated UUID (it becomes the JWT subject, so it must not be guessable).
-- email is stored lower-case; the unique index is the final guard against duplicate sign-ups.
CREATE TABLE users (
    id            CHAR(36)     NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_role CHECK (role IN ('CUSTOMER', 'ADMIN'))
);
