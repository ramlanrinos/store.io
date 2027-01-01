# catalog-service

Categories, products, prices and stock.

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `catalog_db`
- **Status:** M4 in progress. It serves `GET /health`, has the catalog schema, a demo catalog of 100 products and the public read API, the JWT guard, the admin product API, its OpenAPI documentation and (new in M4) the internal stock reservation API (see `ROADMAP.md`).

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"catalog-service","status":"UP"}` |
| GET | `/api/v1/categories` | the 5 categories (a small fixed list, the one list that is not paged) |
| GET | `/api/v1/products` | a page of active products |
| GET | `/api/v1/products/{id}` | one active product, or 404 |

Reading the catalog is public. Everything under `/api/v1/admin/**` needs a token with the `ADMIN` role (see below). Any other path needs a valid token (deny by default). Catalog verifies the token itself with Auth's public key (RS256, expiry, issuer) and never trusts a header from the BFF. Failures are RFC 7807 problem details: `401` for a missing or invalid token, `403` for a valid token without the role.

### Admin product API (needs the `ADMIN` role)
| Method | Path | Does | Success |
|---|---|---|---|
| GET | `/api/v1/admin/products` | page of all products, inactive too; same `q`, `categoryId`, price, `sort`, `page`, `size` as the public list, plus `active=true\|false` | 200 |
| GET | `/api/v1/admin/products/{id}` | one product, active or not | 200, or 404 |
| POST | `/api/v1/admin/products` | create (starts active unless `"active": false`) | 201 and a `Location` header |
| PUT | `/api/v1/admin/products/{id}` | replace all editable fields; an omitted `active` keeps the current value | 200, or 404 |
| DELETE | `/api/v1/admin/products/{id}` | soft delete: sets `active=false`, the row stays; deleting twice is fine | 204, or 404 |
| POST | `/api/v1/admin/products/{id}/restore` | sets `active=true` again | 200, or 404 |
| GET | `/api/v1/admin/products/low-stock?threshold=5&page=0&size=20` | **active** products with stock at or below the threshold, lowest stock first (ties by id), paged; same body as the admin list | 200; 400 for a negative or non-numeric threshold |
| GET | `/api/v1/admin/audit?action=&actor=&page=0&size=20` | the audit log, newest first, filtered by action and by actor id; `size` is 1 to 100 | 200 page of `id`, `actorId`, `action`, `targetType`, `targetId`, `details`, `createdAt`; 400 for a bad filter |

- **Low-stock:** `threshold` defaults to 5 and is capped at 1000 (a higher value is treated as 1000, like `size` is capped at 50). Deleted (inactive) products are never listed. Stock taken by reservations counts, so the list always shows the current stock.
- **Audit log (`audit_log`, migration V5, ADR-0010).** Every admin create, update, delete and restore writes one entry: `PRODUCT_CREATED`, `PRODUCT_UPDATED`, `PRODUCT_DELETED`, `PRODUCT_RESTORED`, with the product id as target and a short `details` text (for example `price: 4500.00 -> 5250.50; stock: 20 -> 7`; text fields only say "name changed" so the log stays short). The entry is saved in the **same transaction** as the change (`AuditLog.record` is `MANDATORY`: it fails when called without a transaction), so both are saved or neither. Only real changes are logged: a `PUT` with identical values, deleting a deleted product or restoring an active one writes nothing, and neither does a failed request. A `PUT` that flips `active` is one `PRODUCT_UPDATED` with `active: ...` in its details. The actor is the `sub` of the verified token, never a value from the request. Stock taken or given back by orders is not an admin action and is not logged. The log is append-only: the entity is immutable, the repository only saves and searches, and the API only reads (database triggers to enforce it are part of the security review). The fields match the Auth and Order logs so the BFF can merge them by time.

Body of POST and PUT: `categoryId` (must exist), `name` (1 to 160 characters), `description` (1 to 5000), `price` (0 or more, at most 2 decimals, at most 10 digits before the point; LKR), `stockQuantity` (0 or more), optional `imageUrl` (`http` or `https` only, at most 500 characters) and optional `active`. Text is trimmed and a blank `imageUrl` is stored as empty. Invalid input is a `400` problem detail listing the bad fields (never the rejected values); an unknown category is also `400`.

### Internal stock API (for the Order service, needs the `X-Internal-Key` header)
Decided in [ADR-0008](../../docs/decisions/ADR-0008-checkout-and-stock-reservation.md). Not for browsers or customers: Nginx and the BFF never forward `/api/v1/internal/**`, and a user token is not accepted there.

| Method | Path | Does | Success |
|---|---|---|---|
| POST | `/api/v1/internal/stock/reservations` | take stock for an order: `{"orderId": 7, "items": [{"productId": 1, "quantity": 2}]}` (1 to 50 items, no product twice, quantity 1 or more). All or nothing. Returns each product's name and current price, for the order's price snapshot | 201, or 200 if the same order already reserved exactly these items |
| DELETE | `/api/v1/internal/stock/reservations/{orderId}` | give the order's reserved stock back; safe to repeat, an unknown order is not an error | 204 |

Errors: `401` for a missing or wrong key. `409` when stock is short: the problem detail lists every short product (`productId`, `requested`, `available`, `reason` = `INSUFFICIENT_STOCK`, `INACTIVE` or `NOT_FOUND`) and nothing is taken. `409` also when the order already has a reservation with different items. `400` for a bad body.

How the last unit is protected: each product is taken with one statement, `UPDATE products SET stock_quantity = stock_quantity - ? WHERE id = ? AND active AND stock_quantity >= ?`. The check and the change are one step inside the database, so two buyers cannot both get the last item. Items are processed in product-id order so two orders never wait on each other in a circle. The `stock_reservations` table remembers what was taken, which makes a repeated request harmless and lets a release put the stock back.

### `GET /api/v1/products`
| Parameter | Meaning | Default |
|---|---|---|
| `page` | page number, starting at 0 | `0` |
| `size` | items per page, **capped at 50** (a larger value is capped, not an error) | `20` |
| `q` | case-insensitive text in the name (max 100 characters; `%` and `_` are plain characters) | none |
| `categoryId` | only this category | none |
| `minPrice`, `maxPrice` | price range in LKR, inclusive, not negative | none |
| `sort` | `price`, `name` or `createdAt`, then `,asc` or `,desc` | `createdAt,desc` |
| `ids` | only these products, e.g. `ids=1,2,3` (at most 50; inactive or unknown ids are left out). Pass `size=50` to get them all. Used by the Cart service | none |

The answer is `{content, page, size, totalElements, totalPages}`. Products with the same value are ordered by id, so paging never repeats or skips a product. A bad parameter returns 400 and an unknown product 404, both as RFC 7807 problem details.

```bash
curl 'http://localhost:8080/api/v1/products?q=bluetooth&categoryId=1&sort=price,asc&size=5'
```

## API documentation
Like the Auth service, Catalog describes itself with OpenAPI (springdoc-openapi 3.0.3):
- `GET /v3/api-docs`: the OpenAPI JSON.
- `GET /swagger-ui.html`: Swagger UI. Log in as an admin through Auth (`POST /api/v1/auth/login`), press **Authorize** and
  paste the `accessToken` to try the admin endpoints. The public endpoints need no token.

Both are public: they describe the API and expose no data, and every endpoint still enforces its own rules. The service is
not reachable from the internet (only Nginx is, and it does not forward these paths). To switch them off, set
`springdoc.swagger-ui.enabled=false` and `springdoc.api-docs.enabled=false`. A test fails if a controller endpoint is
missing from the documentation, or if an admin operation is not marked as needing the bearer token or an internal one the internal key.

## Database
Decisions are in [ADR-0007](../../docs/decisions/ADR-0007-catalog-data-and-api-design.md). Flyway migrations:

| Migration | What it does |
|---|---|
| `V1__baseline.sql` | baseline |
| `V2__catalog_schema.sql` | `categories` and `products`; prices are `DECIMAL(12,2)` in LKR; `CHECK` constraints refuse a negative price or stock; soft delete uses the `active` flag |
| `V3__seed_catalog.sql` | demo data: 5 categories and 100 products (20 each), including a few with stock 0. Deterministic (no random values, fixed timestamps). It is a separate file so it can be left out of a production database later |

| `V4__stock_reservations.sql` | `stock_reservations` (order id, product id, quantity): what an order has taken. Primary key (order, product), a foreign key to `products`, and a `CHECK` that the quantity is positive |
| `V5__audit_log.sql` | the append-only `audit_log` table (actor, action, target, details, time) with indexes on time, action and actor; no foreign key to products |

Indexes on `products`: `(active, category_id, price)` for the main list query, `(active, price)` for the same query without a category, and `(name)` for sorting by name. A test checks with `EXPLAIN` that the category and price list query uses the first one.

Product names are searched with `LIKE '%text%'`, which cannot use an index for the leading wildcard. That is fine for 100 rows (see the consequences in the ADR).

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/catalog_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PUBLIC_KEY` | Auth's public key, base64 of the PEM text on one line (same value as Auth's; generate the pair as described in `services/auth-service/README.md`). Catalog never needs the private key. | none (required) |
| `JWT_ISSUER` | expected token issuer | `store.io-auth` |
| `INTERNAL_API_KEY` | shared secret for the internal stock API (`X-Internal-Key` header), at least 16 characters, for example `openssl rand -hex 24`. The same value goes to the Order service. Never commit it. | none (required) |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the Flyway test starts MySQL 8.4 with Testcontainers).
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/catalog-service:dev .
```
The image runs as a non-root user. It needs the `DB_*` variables at start-up; docker-compose (issue #11) will provide them.
