-- M4: the customer's cart (see ADR-0008). It stores only WHAT is in the cart, never a price:
-- the price comes from Catalog when the cart is shown, and checkout uses Catalog's price at that moment.
-- customer_id is the user id from Auth (a UUID, the token's subject) and product_id is Catalog's id.
-- Both belong to other services, so they are not foreign keys.

CREATE TABLE cart_items (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_id  CHAR(36)     NOT NULL,
    product_id   BIGINT       NOT NULL,
    quantity     INT          NOT NULL,
    created_at   TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    -- One line per product: adding the same product again changes the quantity of the existing line.
    -- This index also serves "all items of one customer".
    CONSTRAINT uq_cart_items_customer_product UNIQUE (customer_id, product_id),
    -- The database refuses a bad quantity even if a bug skips the validation in the service.
    CONSTRAINT ck_cart_items_quantity CHECK (quantity BETWEEN 1 AND 10)
);
