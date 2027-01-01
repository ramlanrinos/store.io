# order-service

Checkout, orders, their price snapshot (M4) and the payment states, pay flow and refunds (M5).

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `order_db`
- **Status:** M5 in progress. Checkout, history, detail, pay, the payment webhook and cancel with refund work. The payment timeout job (#107), the BFF routes (#108) and the payment page (#109) come next.

Order is in charge of checkout ([ADR-0008](../../docs/decisions/ADR-0008-checkout-and-stock-reservation.md)). It reads the customer's items from Cart, asks Catalog to reserve the stock, and keeps its own record with the name and price of every product at that moment, so a later price change never alters an old order. Totals are computed here with `BigDecimal` (LKR). Payment is a simulation: the customer picks a demo scenario, never card data ([ADR-0009](../../docs/decisions/ADR-0009-payments-idempotency-and-webhooks.md)).

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"order-service","status":"UP"}` |

### Order API (needs the `CUSTOMER` role)
The customer is the user id in the access token (`sub`), never an id from the request. A visitor gets `401`, an admin `403`.

| Method | Path | Does | Success |
|---|---|---|---|
| POST | `/api/v1/orders` | check out: header `Idempotency-Key` (required, see below), body `{"shipping": {"name", "line1", "line2" (optional), "city", "phone"}}`. The items come from the cart | 201 with the order, `PENDING_PAYMENT` (stock reserved, nothing paid); 200 for a replay |
| GET | `/api/v1/orders?page=0&size=20` | my orders, newest first (`size` 1 to 50) | 200 page: `content` (`id`, `status`, `total`, `createdAt`), `page`, `size`, `totalElements`, `totalPages` |
| GET | `/api/v1/orders/{id}` | one order: `status`, `total`, `shipping`, `items` (`productId`, `name`, `unitPrice`, `quantity`, `lineTotal`) | 200, or 404 |
| POST | `/api/v1/orders/{id}/pay` | one payment attempt: body `{"scenario": "SUCCESS" \| "DECLINED" \| "DELAYED"}`. The amount is the order's own total | 200 with the order, 404, 409, or 503 |
| POST | `/api/v1/orders/{id}/cancel` | cancel my own order. Unpaid: stock goes back. `PAID` or `PROCESSING`: refunded first, then stock goes back. `SHIPPED` and `DELIVERED` cannot be cancelled or refunded | 200 with the order, 404, 409, or 503 |

The order also shows `failedAttempts` (declined attempts so far), `paymentPending` (an attempt is still running) and `paymentId` (the live payment: pending, paid or refunded; `null` before any, and after declines only), which the page uses to load the transactions from Payment.

### Idempotent checkout (ADR-0009)
The same customer and `Idempotency-Key` (8 to 64 characters: letters, digits, `-`, `_`; a UUID is fine) can only ever create one order. Keys belong to the customer, so two customers may use the same key. The key is looked up before the cart is read:
- same key and same address: the stored order is returned with `200`; nothing is reserved again, and it works even after the cart was emptied;
- same key, different address: `422` (the address is what makes a request "the same");
- same key while the first request still runs, or was cut off midway: `409` "Checkout in progress", retry with the same key (a checkout that crashed midway stays in progress until the clean-up of #97);
- same key after a failed checkout (stock short, a service down): `409` "Checkout already failed", start again with a new key;
- no key, or a malformed one: `400`.

Statuses: `PENDING` (checkout is running, internal), `PENDING_PAYMENT`, `PAID`, `PROCESSING`, `SHIPPED`, `DELIVERED`, `FAILED`, `CANCELLED`, `REFUNDED`. Only these moves exist (one table in `OrderStatus`): `PENDING` to `PENDING_PAYMENT` or `CANCELLED`; `PENDING_PAYMENT` to `PAID`, `FAILED` or `CANCELLED`; `PAID` to `PROCESSING` or `REFUNDED`; `PROCESSING` to `SHIPPED` or `REFUNDED`; `SHIPPED` to `DELIVERED`. `DELIVERED`, `FAILED`, `CANCELLED` and `REFUNDED` are final.

### Admin API and fulfilment (M6, ADR-0010, needs the `ADMIN` role)
A visitor gets `401`, a customer `403`. Lists use the same page shape as the customer API; `size` is 1 to 100.

| Method | Path | Does | Success |
|---|---|---|---|
| GET | `/api/v1/admin/orders?status=&customerId=&page=0&size=20` | every order, newest first, filtered by status and by customer | 200 page of `id`, `customerId`, `status`, `total`, `createdAt`; 400 for a bad filter |
| GET | `/api/v1/admin/orders/{id}` | any order: `customerId`, `refundInProgress` and `order` (the same body as the customer API) | 200, or 404 |
| POST | `/api/v1/admin/orders/{id}/process` | `PAID` to `PROCESSING` | 200, 404, or 409 |
| POST | `/api/v1/admin/orders/{id}/ship` | `PROCESSING` to `SHIPPED` | 200, 404, or 409 |
| POST | `/api/v1/admin/orders/{id}/deliver` | `SHIPPED` to `DELIVERED` | 200, 404, or 409 |
| POST | `/api/v1/admin/orders/{id}/refund` | refund a `PAID` or `PROCESSING` order: Payment refunds first, then the stock goes back, then `REFUNDED` | 200, 404, 409, or 503 |
| GET | `/api/v1/admin/orders/summary?period=ALL` | the dashboard numbers: `period` is `ALL` (default), `LAST_7_DAYS` or `LAST_30_DAYS`; returns `totalOrders`, `ordersByStatus` (every status, zeros included) and `revenue` (`currency` LKR, `gross`, `refunded`, `net`) | 200; 400 for an unknown period |
| GET | `/api/v1/admin/audit?action=&actor=&page=0&size=20` | the audit log, newest first, filtered by action and by actor id | 200 page of `id`, `actorId`, `action`, `targetType`, `targetId`, `details`, `createdAt`; 400 for a bad filter |

- Each move is **one conditional `UPDATE`** that checks the expected status and that no refund is in progress. Two admins clicking at once: one gets `200`, the other `409` (the order already moved on). A repeat is also a `409`.
- **Refund claim.** Cancelling a `PAID` or `PROCESSING` order first sets `refund_claimed` in one conditional update. From then on the order cannot move forward (`409 "has a refund in progress"`), so a parcel cannot be shipped while the money is being given back. If the refund call fails (`503`) the claim stays, because the money state is then unknown. The customer's retry (or the admin refund of the next task) finishes it; the refund and the stock release are idempotent.
- **Admin refund.** It runs the same code as the customer's cancel of a paid order (claim, Payment refund, stock release, `REFUNDED`); only the caller check differs (role instead of ownership). A second call, or an order in any other state (shipped, delivered, already refunded), is a `409` and refunds nothing. If Payment or Catalog is down the answer is `503`, the order stays as it was but claimed, and a retry (by the admin or by the customer) finishes it.
- **Summary (ADR-0010).** One aggregate query groups the orders by status (counts and sums are computed by MySQL, at most one row per status comes back), and the money is added up with `BigDecimal`. `PAID`, `PROCESSING`, `SHIPPED` and `DELIVERED` orders are **net** revenue, `REFUNDED` orders are **refunded**, `gross` is both together (everything that was paid), and all other statuses never produced money. With no orders everything is zero. The period is counted from the order's **creation** date, because Order has no paid-at time yet (a known simplification). The query is answered from the covering index `idx_orders_status_created_total` (V8), and a test checks the `EXPLAIN` plan.
- **Audit log (`audit_log`, migration V7).** Every admin `process`, `ship`, `deliver` and refund writes one entry: `ORDER_PROCESSED`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `ORDER_REFUNDED`, with the order id as target and, for moves, `details` such as `PAID -> PROCESSING`. The entry is saved in the **same transaction** as the status change (`AuditLog.record` is `MANDATORY`: it fails when called without a transaction), and only if the order really changed. So a refused move, a repeat, or a failed refund leaves no entry, and if the entry cannot be saved the change is rolled back. The actor is the `sub` of the verified token, never a value from the request. A refund is logged when it **finishes**, with the admin who finished it. The customer's own cancel is not an admin action and is not logged. The log is append-only: the entity is immutable, the repository only saves and searches, and the API only reads (database triggers to enforce it are part of the security review). The fields match the Auth audit log so the BFF can merge both by time.

### Paying (ADR-0009)
- Order calls Payment with `X-Internal-Key`, the order's stored total and the idempotency key `order-<id>-attempt-<n>` (`n` = declined attempts + 1). A double click is a replay of the same attempt in Payment, never a second charge.
- `SUCCESS`: the order becomes `PAID`. `DECLINED`: it stays `PENDING_PAYMENT` and the attempt is counted once; after `PAYMENT_MAX_ATTEMPTS` declines it becomes `FAILED` and the stock goes back to Catalog. `DELAYED`: the attempt stays pending (no second pay, no cancel) until Payment's webhook says it succeeded.
- If Payment is slow or down the answer is `503` and the order is unchanged; trying again is safe.
- The answer to the pay call and the webhook go through the same idempotent method. If a payment succeeds after its order was cancelled or failed, Order asks Payment for a refund at once.
- Payment timeout: a job runs every `ORDER_TIMEOUT_POLL_SECONDS`. An order still `PENDING_PAYMENT` after `PAYMENT_TIMEOUT_MINUTES` (counted from `created_at`) is checked: if it has a pending attempt, Order asks Payment first, and a `SUCCEEDED` answer makes it `PAID`. Otherwise one conditional update makes it `FAILED` (only one caller can win the race with a payment or a cancel) and the stock goes back to Catalog, best effort. Running the job again is safe. If Payment cannot be reached the order is skipped until the next run. A payment that succeeds later is refunded.
- Cancelling a `PAID` order: the refund call comes first, then the stock is released and the order becomes `REFUNDED`. If either call fails the answer is `503`, the order keeps its status (and stays claimed for the refund, see below), and a retry is safe (the refund and the release are idempotent). Orders that were `CONFIRMED` before M5 became `PAID` without a payment id; cancelling one asks for no refund because nothing was charged.

### Payment webhook (called by Payment only)
| Method | Path | Does |
|---|---|---|
| POST | `/api/v1/internal/payment-events` | no token. Headers `X-Webhook-Timestamp` (seconds) and `X-Webhook-Signature` (hex HMAC-SHA256 of `timestamp + "." + body` with `PAYMENT_WEBHOOK_SECRET`). Body `{eventId, paymentId, orderId, type, occurredAt}` |

A wrong signature, a missing header or a timestamp more than 5 minutes away (older or in the future) gets `401` and changes nothing. The signature is checked on the raw body before it is parsed and compared in constant time. The same `eventId` twice changes the order once and both calls get `200`. An event is stored only after it was applied, so if applying fails (for example Payment is down during a late refund) the answer is `503`, Payment retries, and nothing is lost.

What the answers mean:
- `400`: the address is invalid, or the cart is empty (no order is stored).
- `409` on checkout: not enough stock, or an `Idempotency-Key` problem (see above). The problem has an `errors` list with one entry per short product (`productId`, `requested`, `available`, `reason`). Nothing is reserved, and the attempt is stored as a `CANCELLED` order with no lines.
- `409` on pay: the order is not `PENDING_PAYMENT`, an attempt is already running, or Payment refused the attempt.
- `409` on cancel: the order cannot be cancelled now (already cancelled, failed or refunded, or an attempt is still running).
- `404`: no such order, or it is someone else's (the two look the same).
- `503`: Cart, Catalog or Payment was too slow or down. Every call between services has a timeout, so this comes quickly, never as a hanging request. A failed pay or a failed refund leaves the order as it was; the customer can retry. Cancelling an unpaid order changes the status first (a payment may be succeeding at that moment) and gives the stock back best effort: if Catalog fails then, the order is still `CANCELLED` and the stock stays reserved until the clean-up planned for M7.
- If Cart cannot be emptied after the stock is reserved, the order still stands and the failure is only logged.
- Known limitation (ADR-0008): if Order crashes between the stock reservation and saving the result, the stock stays reserved. Automatic clean-up of such orders is planned for M7.

## API documentation
The running service describes itself (springdoc): Swagger UI at `/swagger-ui.html` and the OpenAPI JSON at `/v3/api-docs`. Both are public and expose no data; they are not forwarded by Nginx. A test fails if an endpoint is missing from the documentation or is not marked as needing the bearer token.

## Database
Flyway migrations:

| Migration | What it does |
|---|---|
| `V1__baseline.sql` | baseline |
| `V2__orders.sql` | `orders` (numeric id, customer id as a UUID, status with a `CHECK`, total, delivery address, timestamps). The id is a number because Catalog's reservation is keyed by it |
| `V3__order_items.sql` | `order_items` (product id, name and unit price snapshot, quantity), a foreign key to `orders`, one line per product, and `CHECK`s for price and quantity |
| `V4__order_payment.sql` | the payment states (the `CHECK` is replaced; old `CONFIRMED` rows become `PAID`), `failed_attempts`, `payment_id`, `payment_pending`, and `payment_events` (applied webhook event ids, one row each) |
| `V5__checkout_idempotency.sql` | `idempotency_key` and `request_hash` on `orders` (null on old orders) and a unique constraint on (`customer_id`, `idempotency_key`) |
| `V6__fulfilment.sql` | widens the status `CHECK` with `PROCESSING`, `SHIPPED` and `DELIVERED` (existing orders are unchanged), adds `refund_claimed` (default false) and an index on (`status`, `id`) for the admin list |
| `V7__audit_log.sql` | the append-only `audit_log` table (actor, action, target, details, time) with indexes on time, action and actor; no foreign key to orders |
| `V8__summary_index.sql` | the covering index (`status`, `created_at`, `total`) that answers the admin summary from the index alone |

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/order_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PUBLIC_KEY` | Auth's public key, base64 of the PEM text on one line (same value as Auth's; see `services/auth-service/README.md`). Order never needs the private key. | none (required) |
| `JWT_ISSUER` | expected token issuer | `store.io-auth` |
| `INTERNAL_API_KEY` | shared secret sent to Cart's and Catalog's internal APIs (`X-Internal-Key`), at least 16 characters. The same value goes to Cart and Catalog. Never commit it. | none (required) |
| `CART_URL` | where Cart is, e.g. `http://cart-service:8080` | none (required) |
| `CART_CONNECT_TIMEOUT` / `CART_READ_TIMEOUT` | how long to wait to connect to Cart / for its answer | `2s` / `3s` |
| `CATALOG_URL` | where Catalog is, e.g. `http://catalog-service:8080` | none (required) |
| `CATALOG_CONNECT_TIMEOUT` / `CATALOG_READ_TIMEOUT` | how long to wait to connect to Catalog / for its answer | `2s` / `3s` |
| `PAYMENT_URL` | where Payment is, e.g. `http://payment-service:8080` | none (required) |
| `PAYMENT_CONNECT_TIMEOUT` / `PAYMENT_READ_TIMEOUT` | how long to wait to connect to Payment / for its answer | `2s` / `5s` |
| `PAYMENT_WEBHOOK_SECRET` | the secret Payment signs its webhooks with, at least 16 characters. The same value goes to Payment. Never commit it. | none (required) |
| `PAYMENT_MAX_ATTEMPTS` | declined attempts before an order is `FAILED` | `3` |
| `PAYMENT_TIMEOUT_MINUTES` | minutes an order may stay `PENDING_PAYMENT` before the timeout job fails it | `15` |
| `ORDER_TIMEOUT_POLL_SECONDS` | how often the timeout job runs | `30` |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the integration tests start MySQL 8.4 with Testcontainers). The tests use small fake Cart, Catalog and Payment servers, so no other service has to run.
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/order-service:dev .
```
The image runs as a non-root user. It needs the variables from the configuration table above at start-up; docker-compose provides them.
