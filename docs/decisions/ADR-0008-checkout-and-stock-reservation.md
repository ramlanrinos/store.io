# ADR-0008: Cart, checkout and stock reservation

- **Status:** Accepted
- **Date:** 2026-12

## Context
M4 lets a customer put products in a cart and place an order. Stock lives in Catalog, orders live in Order, and each
service owns its own database. One MySQL transaction cannot span two databases, and the saga and outbox that solve
this properly arrive in M7. M4 needs a design that is correct for the main cases (above all, the last item cannot be
sold twice) and that is honest about what it does not cover yet.

## Decision
- **Cart (cart_db):** `cart_items` (id, customer_id, product_id, quantity, created_at, updated_at) with a unique key on
  (customer_id, product_id). It stores no price. Quantity per product is 1–10. Only `CUSTOMER` may use it; the
  customer id comes from the JWT `sub`, never from the request.
- **Cart view:** Cart asks Catalog for name, current price and stock of the products in the cart
  (`GET /api/v1/products?ids=1,2,3`, public, capped at 50 ids) and computes line and cart totals with `BigDecimal`.
  This price is for display. Checkout uses the price Catalog returns at reservation time.
- **Stock reservation (catalog_db):** Order calls `POST /api/v1/internal/stock/reservations` with
  `{orderId, items[{productId, quantity}]}`. In one transaction, items sorted by product id (to avoid deadlocks), each
  runs `UPDATE products SET stock_quantity = stock_quantity - ? WHERE id = ? AND active = TRUE AND stock_quantity >= ?`.
  If any update changes 0 rows, the transaction rolls back and the answer is 409 with the short items. The database
  decides atomically, so two buyers of the last unit cannot both succeed.
- **Idempotency and release:** a `stock_reservations` table (order_id, product_id, quantity, created_at; primary key
  (order_id, product_id)) records what was taken. Repeating the same call for the same order changes nothing.
  `DELETE /api/v1/internal/stock/reservations/{orderId}` puts the stock back and removes the rows (also idempotent).
- **Price snapshot:** a successful reservation returns each product's name and current price. Order stores them in
  `order_items` (product_id, product_name, unit_price, quantity). Later price changes never alter an old order.
- **Orders (order_db):** `orders` (id, customer_id, status, total, shipping name, address lines, city, phone,
  created_at, updated_at) and `order_items`. Status is `PENDING`, `CONFIRMED` or `CANCELLED`. The total is computed
  in Order with `BigDecimal`.
- **Checkout flow (in Order):** insert the order as `PENDING`; read the cart from Cart; reserve stock in Catalog;
  on success store the items and total, set `CONFIRMED`, clear the cart; if stock is short set `CANCELLED` and return
  409 with the details. If clearing the cart fails, the order still stands.
- **Customer cancel:** a customer may cancel their own `CONFIRMED` order. Order sets `CANCELLED` and asks Catalog to
  release the reservation.
- **Service-to-service access:** `/api/v1/internal/**` in Catalog requires an `X-Internal-Key` header equal to the
  `INTERNAL_API_KEY` environment variable. Nginx and the BFF never expose these paths. Cart and Order each read the
  same variable. No JWT is used, so a customer token can never change stock.
- **Token checks:** Cart and Order verify the JWT with Auth's public key, as Catalog does (ADR-0005, ADR-0007). The
  four small security classes are copied from Catalog.
- **Timeouts:** every call between services has a connect and a read timeout.
- **No payment yet:** `CONFIRMED` is the happy path in M4. Payment states arrive in M5.

## Alternatives considered
- **Forward the customer's token to Catalog's stock endpoint:** simple, but then a customer token would be allowed to
  change stock. Rejected.
- **Service tokens issued by Auth:** cleaner and expiring, but a whole extra feature. Revisit with M7.
- **Read stock, then update it (check-then-act):** two buyers can both pass the check. Rejected; the conditional
  `UPDATE` is the check.
- **Pessimistic row locks (`SELECT ... FOR UPDATE`):** also correct, but holds locks longer and needs more code than
  a conditional update.
- **Distributed transaction (XA, 2PC):** not supported by the stack and far too heavy.
- **Saga with events now:** the right long-term answer, but RabbitMQ and the outbox are M7.
- **Price stored in the cart:** goes stale and can be tampered with. Cart stores ids and quantities only.
- **Shared Maven module for the JWT guard:** less copying, but it is a bigger decision. Copying keeps each service
  independent and easy to read for now.

## Consequences
- (+) The last item cannot be sold twice, however many buyers arrive together.
- (+) Retries are safe because reservation and release are idempotent per order.
- (+) Old orders keep the price the customer paid.
- (−) If Order crashes after the reservation but before it saves the result, the stock stays reserved for an order
  that never confirmed. The `PENDING` row makes it findable, but automatic clean-up is M7 work.
- (−) A shared key is a single secret for all internal calls. It is fine inside one private network and is replaced
  when service-to-service auth is revisited.
- (−) Three copies of the JWT guard must be kept in step by hand.
- (−) A cart can show an item as in stock that is gone by checkout. Checkout is the authority and reports it.
