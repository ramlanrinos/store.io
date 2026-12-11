-- M3: the catalog tables (see ADR-0007). Prices are LKR.

CREATE TABLE categories (
    id    BIGINT AUTO_INCREMENT PRIMARY KEY,
    name  VARCHAR(80) NOT NULL,
    slug  VARCHAR(80) NOT NULL,
    CONSTRAINT uq_categories_slug UNIQUE (slug)
);

CREATE TABLE products (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    category_id     BIGINT        NOT NULL,
    name            VARCHAR(160)  NOT NULL,
    description     TEXT          NOT NULL,
    price           DECIMAL(12,2) NOT NULL,
    stock_quantity  INT           NOT NULL DEFAULT 0,
    image_url       VARCHAR(500)  NULL,
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id) REFERENCES categories (id),
    -- The database refuses bad values even if a bug skips the validation in the service.
    CONSTRAINT ck_products_price CHECK (price >= 0),
    CONSTRAINT ck_products_stock CHECK (stock_quantity >= 0),
    -- "Active products, optionally in one category, sorted by price" is the main list query.
    INDEX idx_products_active_category_price (active, category_id, price),
    INDEX idx_products_active_price (active, price),
    INDEX idx_products_name (name)
);
