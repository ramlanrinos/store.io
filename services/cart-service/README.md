# cart-service

Each customer's shopping cart (M4).

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `cart_db`
- **Status:** M4 in progress. The cart API, the internal API for the Order service and the JWT guard are done. The BFF routes and the pages come with the next M4 issues.

The cart stores only product ids and quantities, never a price ([ADR-0008](../../docs/decisions/ADR-0008-checkout-and-stock-reservation.md)). When the cart is shown, Cart asks Catalog's public API for names, current prices and stock, and computes line totals and the cart total with `BigDecimal` (LKR). Checkout does not trust these numbers: Order takes the price from Catalog at the moment it reserves the stock.

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"cart-service","status":"UP"}` |

### Customer cart API (needs the `CUSTOMER` role)
The customer is the user id in the access token (`sub`), never an id from the request. A visitor gets `401`, an admin `403`.

| Method | Path | Does | Success |
|---|---|---|---|
| GET | `/api/v1/cart` | the cart: `items` (`productId`, `name`, `unitPrice`, `quantity`, `lineTotal`, `stockQuantity`, `imageUrl`, `available`), `total` and `itemCount` | 200 (empty list for an empty cart), or 503 |
| POST | `/api/v1/cart/items` | add `{"productId": 1, "quantity": 2}`; a product already in the cart gets the quantity added (never above 10) | 200 with `{productId, quantity}` |
| PUT | `/api/v1/cart/items/{productId}` | set the quantity `{"quantity": 3}` | 200, or 404 if it is not in the cart |
| DELETE | `/api/v1/cart/items/{productId}` | remove (fine if it was not there) | 204 |
| DELETE | `/api/v1/cart` | empty the cart | 204 |

Rules: quantity per product is 1 to 10 (a bad value is `400`, a decimal such as `1.5` is `400` too); at most 50 different products (`409`); an unknown or no longer sold product on add is `404`.

In the cart view a product that Catalog no longer sells has `available: false`, no name or price, and is left out of `total` and `itemCount`. `stockQuantity` is shown so the page can warn when `quantity` is more than what is left. If Catalog is slow or down, the cart view and "add" answer `503` (never a hanging request); update, remove and empty need no Catalog and keep working.

### Internal API (for the Order service, needs the `X-Internal-Key` header)
Not for browsers or customers: Nginx and the BFF never forward `/api/v1/internal/**`, and a user token is not accepted there.

| Method | Path | Does | Success |
|---|---|---|---|
| GET | `/api/v1/internal/carts/{customerId}` | the customer's items: `{"customerId": "f350cb72-3667-4acd-8773-bd849b75fd85", "items": [{"productId": 1, "quantity": 2}]}`, no prices | 200 |
| DELETE | `/api/v1/internal/carts/{customerId}` | empty that customer's cart (Order does this after a confirmed checkout); safe to repeat | 204 |

A missing or wrong key is `401`.

## API documentation
The running service describes itself (springdoc): Swagger UI at `/swagger-ui.html` and the OpenAPI JSON at `/v3/api-docs`. Both are public and expose no data; they are not forwarded by Nginx. A test fails if an endpoint is missing from the documentation or is not marked as needing the bearer token or the internal key.

## Database
Flyway migrations:

| Migration | What it does |
|---|---|
| `V1__baseline.sql` | baseline |
| `V2__cart_items.sql` | `cart_items` (customer id as a UUID, product id, quantity). One line per customer and product (unique key), and a `CHECK` that the quantity is 1 to 10. No price column. The ids belong to other services, so they are not foreign keys |

Adding a product uses one `INSERT ... ON DUPLICATE KEY UPDATE`, so two requests at the same moment cannot create two lines or lose an increase.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/cart_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PUBLIC_KEY` | Auth's public key, base64 of the PEM text on one line (same value as Auth's; see `services/auth-service/README.md`). Cart never needs the private key. | none (required) |
| `JWT_ISSUER` | expected token issuer | `store.io-auth` |
| `INTERNAL_API_KEY` | shared secret for the internal API (`X-Internal-Key`), at least 16 characters, for example `openssl rand -hex 24`. The same value goes to Catalog and Order. Never commit it. | none (required) |
| `CATALOG_URL` | where Catalog is, e.g. `http://catalog-service:8080` | none (required) |
| `CATALOG_CONNECT_TIMEOUT` | how long to wait to connect to Catalog | `2s` |
| `CATALOG_READ_TIMEOUT` | how long to wait for Catalog's answer | `3s` |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the integration tests start MySQL 8.4 with Testcontainers). The tests use a small fake Catalog, so no other service has to run.
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/cart-service:dev .
```
The image runs as a non-root user. It needs the variables from the configuration table above at start-up; docker-compose provides them.
