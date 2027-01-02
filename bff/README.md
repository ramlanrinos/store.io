# bff

The Node.js backend-for-frontend (see ADR-0002). It is the only backend the browser talks to.

- **Stack:** Node.js 24 (LTS), TypeScript 5 (strict), Express 5, npm, Vitest (see ADR-0004)
- **Owns:** the browser session (HttpOnly cookie, from M2), aggregation of data from several services, response shaping
- **Does not own:** business logic and data storage. Those belong to the Spring Boot services.
- **Status:** health/status (issue #9) and session routes: register, login, me, logout (issue #37) the catalog routes (issue #60) and the cart and order routes (M4). The browser holds only an HttpOnly cookie; tokens stay in the BFF.

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"bff","status":"UP"}` |
| GET | `/bff/status` | `{"services":{"auth":"UP","catalog":"UP","cart":"UP","order":"UP","payment":"DOWN"}}` |

| POST | `/bff/auth/register` | Forwards email and password to Auth. `201` with the new user, or Auth's error. No login. |
| POST | `/bff/auth/login` | Creates a session and sets the `sid` cookie. Body: `{"id","role"}`. Never returns tokens. |
| GET | `/bff/auth/me` | `{"id","role"}` of the session. `401` without a valid session. |
| POST | `/bff/auth/logout` | Revokes the refresh token in Auth, deletes the session, clears the cookie. Always `204`. |
| GET | `/bff/admin/ping` | Role guard demo: `200` for ADMIN, `403` for CUSTOMER, `401` without a session. |
| GET | `/bff/catalog/categories` | Public. Catalog's `GET /api/v1/categories`. |
| GET | `/bff/catalog/products` | Public. Catalog's product page. Forwards only `q`, `categoryId`, `minPrice`, `maxPrice`, `sort`, `page`, `size`. |
| GET | `/bff/catalog/products/{id}` | Public. One active product. |
| GET | `/bff/admin/products` | ADMIN. All products including inactive; also forwards `active`. |
| GET | `/bff/admin/products/{id}` | ADMIN. One product, active or not. |
| POST | `/bff/admin/products` | ADMIN. Create. Body is forwarded to Catalog as is. |
| PUT | `/bff/admin/products/{id}` | ADMIN. Replace the editable fields. |
| DELETE | `/bff/admin/products/{id}` | ADMIN. Soft delete (`204`). |
| POST | `/bff/admin/products/{id}/restore` | ADMIN. Undo a soft delete. Send `{}` as the body (the CSRF guard needs JSON). |
| GET | `/bff/admin/users` | ADMIN. Auth's user list. Forwards only `role`, `status`, `page`, `size`. |
| POST | `/bff/admin/users/{id}/lock` | ADMIN. Lock an account (Auth decides who may be locked). `{id}` must be a UUID. Send `{}` as the body. |
| POST | `/bff/admin/users/{id}/unlock` | ADMIN. Unlock an account. Send `{}` as the body. |
| GET | `/bff/admin/orders` | ADMIN. All orders, newest first. Forwards only `status`, `customerId`, `page`, `size`. |
| GET | `/bff/admin/orders/{id}` | ADMIN. One order, any customer. |
| POST | `/bff/admin/orders/{id}/process` | ADMIN. `PAID` to `PROCESSING`. Same for `/ship` (to `SHIPPED`), `/deliver` (to `DELIVERED`) and `/refund`. Send `{}` as the body; nothing from it is forwarded. Order's `404`, `409` and `503` pass through. |
| GET | `/bff/admin/low-stock` | ADMIN. Active products at or under a stock threshold. Forwards only `threshold`, `page`, `size`. |
| GET | `/bff/admin/dashboard` | ADMIN. One answer from three services (see below). Forwards only `period` (to Order) and `threshold` (to Catalog). |
| GET | `/bff/admin/audit` | ADMIN. The three audit logs merged by time (see below). Accepts `service`, `actor`, `action`, `page`, `size`. |
| GET | `/bff/cart` | CUSTOMER. The cart with names, prices, stock and totals (Cart's `GET /api/v1/cart`). |
| POST | `/bff/cart/items` | CUSTOMER. Add a product: `{"productId", "quantity"}`. Body is forwarded as is. |
| PUT | `/bff/cart/items/{productId}` | CUSTOMER. Set the quantity: `{"quantity"}`. |
| DELETE | `/bff/cart/items/{productId}` | CUSTOMER. Remove a product (`204`). Send `{}` as the body. |
| DELETE | `/bff/cart` | CUSTOMER. Empty the cart (`204`). Send `{}` as the body. |
| POST | `/bff/orders` | CUSTOMER. Check out. Header `Idempotency-Key` (passed to Order untouched, the only route that passes it; Order answers `400` if it is missing or malformed). Body: `{"shipping": {"name","line1","line2","city","phone"}}`. The items come from the cart. `201` with the order, `200` for a replay of the same key, `422` for the same key with another address, `409` while that checkout is still running or after it failed. |
| GET | `/bff/orders` | CUSTOMER. My orders, newest first. Forwards only `page` and `size`. |
| GET | `/bff/orders/{id}` | CUSTOMER. One of my orders (`404` if it is not mine). |
| POST | `/bff/orders/{id}/pay` | CUSTOMER. One payment attempt. Body: `{"scenario": "SUCCESS" \| "DECLINED" \| "DELAYED"}`. Any other value is `400` and Order is not called; only `scenario` is forwarded. Order's answer (`200`, `404`, `409`, `503`) passes through. |
| POST | `/bff/orders/{id}/cancel` | CUSTOMER. Cancel my order. An unpaid order is cancelled; a `PAID` order is refunded first (Order does this). Send `{}` as the body. |
| GET | `/bff/payments/{id}` | CUSTOMER. One of my payments (`404` if it is not mine). |
| GET | `/bff/payments/{id}/transactions` | CUSTOMER. The transaction history of one of my payments. |

The catalog routes only forward. Catalog does the validation, searching and money handling, and its answers (including
its `400` and `404` problem details) come back unchanged. Public reads send no token. Admin routes need an ADMIN
session, then send the session's access token to Catalog, which checks the role again. A product `{id}` must be digits
only (otherwise `404`), and a repeated query parameter is ignored. If Catalog is down or slow, the answer is `502`
problem details ("Catalog service unavailable").

**Admin routes that combine services.** The dashboard asks Order (`/admin/orders/summary`), Auth (`/admin/users/summary`)
and Catalog (`/admin/products/low-stock`, one row, only the total is used) at the same time, each with a 2 second
timeout. The answer is `{"orders", "customers", "lowStock"}`, each `{"status":"OK","data":...}` or
`{"status":"UNAVAILABLE"}`. A service that is unreachable, slow, answers 5xx, or refuses the token only marks its own part
unavailable; the answer is still `200`. A `400` from a service (for example a bad `period`) is a caller mistake and is
relayed as it is. The BFF computes nothing: what counts as revenue or a customer is decided by the services.

The audit route asks each service for its newest `(page+1)*size` entries, merges them newest first (ties: auth, order,
catalog, then higher id), adds `"service"` to each entry and returns the requested page as `{"items","page","size","services"}`.
`services` shows `OK`, `UNAVAILABLE` or `SKIPPED` per log, so an outage is visible instead of silently hiding entries.
Only the newest 100 entries per log can be reached: `(page+1)*size` must be at most 100 (else `400`), and `size` is at
most 50. `actor` must be a user id and `action` capital letters and underscores (else `400`). A service that answers
`400` for an action it does not know counts as "no entries"; if every service does, the answer is `400`. Auth pages its
lists as `items` and Order and Catalog as `content`; the BFF reads both.

The cart and order routes only forward as well. They need a session with the CUSTOMER role (`401` without a session,
`403` for an admin) and send the session's access token to Cart or Order, which check it again. The customer is the
token's user, so nothing in the request can name another customer. Totals, limits, stock and prices are decided by the
services, and their answers (including `409` problem details such as the list of short products) come back
unchanged. Ids must be digits only (otherwise `404`). The services' internal APIs (`/api/v1/internal/**`) have no
route here and the BFF never sends the internal key. Writes need a JSON body because of the CSRF guard, so calls
without a body (remove, empty, cancel) must send `{}`; the BFF does not forward it. If Cart or Order is down or slow,
the answer is `502` problem details.

`/bff/status` calls `GET /health` on each service in parallel. A service that is unreachable, slow (timeout), or does
not answer `{"status":"UP"}` is reported as `DOWN`. One bad service never breaks the others. Unknown paths and
unexpected errors return RFC 7807 problem details.

## Sessions and protection (ADR-0006)
- **Session:** a random 256-bit id in the `sid` cookie (`HttpOnly; SameSite=Lax; Path=/`, plus `Secure` when
  `COOKIE_SECURE=true`). The store keeps `{access token, refresh token, user id, role}` in memory, so a BFF restart
  logs everyone out (Redis in M7). Idle timeout 30 min, absolute timeout 8 h.
- **Refresh:** if the access token expires in under 60 s, the BFF refreshes it before the request. Parallel requests
  share one refresh, because Auth rotates refresh tokens and treats a reused one as theft.
- **CSRF:** POST, PUT, PATCH and DELETE need an `Origin` equal to `PUBLIC_ORIGIN` and `Content-Type: application/json`
  (`403` otherwise). This adds to `SameSite=Lax`.
- **Rate limit:** login and register, per client IP (`RATE_LIMIT_MAX` per minute, then `429`). The BFF trusts one proxy
  hop (Nginx) for the client IP.
- **Roles:** `/bff/admin/*` needs role ADMIN and `/bff/cart/*` and `/bff/orders/*` need role CUSTOMER in the session; the services check the role again on their own.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `AUTH_URL`, `CATALOG_URL`, `CART_URL`, `ORDER_URL`, `PAYMENT_URL` | base URL of each service, e.g. `http://localhost:8081` | none (required, the BFF refuses to start without them) |
| `PORT` | HTTP port | `3000` |
| `PING_TIMEOUT_MS` | timeout per service ping | `2000` |
| `PUBLIC_ORIGIN` | the origin browsers use (Nginx); the CSRF check compares `Origin` with it | `http://localhost:8080` |
| `COOKIE_SECURE` | `true` adds `Secure` to the cookie (needs HTTPS, M8) | `false` |
| `SESSION_IDLE_MINUTES`, `SESSION_ABSOLUTE_HOURS` | session timeouts | `30`, `8` |
| `RATE_LIMIT_MAX` | login/register requests per IP per minute | `10` |

## Run and test
Needs Node 24 (`.nvmrc`; with nvm run `nvm use`).
```bash
npm install
npm test            # Vitest, no running services needed (fetch is mocked)
npm run typecheck
npm run dev         # needs the five *_URL variables set
```

## Docker image
```bash
docker build -t store-io/bff:dev .
```
The image runs as the non-root `node` user. docker-compose (issue #11) will provide the `*_URL` variables.
