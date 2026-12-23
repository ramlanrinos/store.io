# order-service

Checkout, orders and their price snapshot (M4). Payment arrives in M5.

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `order_db`
- **Status:** M4 in progress. Checkout, order history, order detail and cancel work. The BFF routes and the pages come with the next M4 issues.

Order is in charge of checkout ([ADR-0008](../../docs/decisions/ADR-0008-checkout-and-stock-reservation.md)). It reads the customer's items from Cart, asks Catalog to reserve the stock, and keeps its own record with the name and price of every product at that moment, so a later price change never alters an old order. Totals are computed here with `BigDecimal` (LKR).

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"order-service","status":"UP"}` |

### Order API (needs the `CUSTOMER` role)
The customer is the user id in the access token (`sub`), never an id from the request. A visitor gets `401`, an admin `403`.

| Method | Path | Does | Success |
|---|---|---|---|
| POST | `/api/v1/orders` | check out: body `{"shipping": {"name", "line1", "line2" (optional), "city", "phone"}}`. The items come from the cart | 201 with the confirmed order |
| GET | `/api/v1/orders?page=0&size=20` | my orders, newest first (`size` 1 to 50) | 200 page: `content` (`id`, `status`, `total`, `createdAt`), `page`, `size`, `totalElements`, `totalPages` |
| GET | `/api/v1/orders/{id}` | one order: `status`, `total`, `shipping`, `items` (`productId`, `name`, `unitPrice`, `quantity`, `lineTotal`) | 200, or 404 |
| POST | `/api/v1/orders/{id}/cancel` | cancel my own `CONFIRMED` order and give the stock back | 200 with the order, 404, or 409 |

Statuses: `PENDING` (checkout is running), `CONFIRMED`, `CANCELLED`.

What the answers mean:
- `400`: the address is invalid, or the cart is empty (no order is stored).
- `409` on checkout: not enough stock. The problem has an `errors` list with one entry per short product (`productId`, `requested`, `available`, `reason`). Nothing is reserved, and the attempt is stored as a `CANCELLED` order with no lines.
- `409` on cancel: the order is not `CONFIRMED` (for example it was already cancelled).
- `404`: no such order, or it is someone else's (the two look the same).
- `503`: Cart or Catalog was too slow or down. Every call between services has a timeout, so this comes quickly, never as a hanging request. A failed cancel leaves the order `CONFIRMED`; the customer can retry.
- If Cart cannot be emptied after the order is confirmed, the order still stands and the failure is only logged.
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
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the integration tests start MySQL 8.4 with Testcontainers). The tests use small fake Cart and Catalog servers, so no other service has to run.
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
