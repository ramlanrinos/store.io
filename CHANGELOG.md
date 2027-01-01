# Changelog

All notable changes to store.io are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/)
and the project uses [Semantic Versioning](https://semver.org/). One entry per tagged milestone release.

## [Unreleased]

## [0.5.0] - 2027-01-01

Milestone 5, demo payments: checkout now goes through a simulated payment gateway that behaves like a real one. A customer
pays, can be declined and try again, can wait for a delayed result, and can get a refund. Sending the same payment or the
same checkout twice never charges or orders twice. There is no real card data anywhere.

### Added
- **Payment service:** demo scenarios `SUCCESS`, `DECLINED` and `DELAYED` (the customer picks one; no card fields), an
  `Idempotency-Key` on every payment (the same key and request returns the first payment, the same key with another request
  is `422`, a second live payment for the same order is `409`), full refunds, a transaction history per payment, and a
  signed webhook to Order (HMAC-SHA256 of timestamp and body with `PAYMENT_WEBHOOK_SECRET`, retried with the same event id).
  Payment's internal API needs the `X-Internal-Key` header.
- **Order service:** states `PENDING_PAYMENT`, `PAID`, `FAILED` and `REFUNDED`; `POST /api/v1/orders/{id}/pay` (the amount is
  always Order's own stored total); a webhook receiver that checks the signature and the age of the timestamp and applies
  each event once; a limit of declined attempts (`PAYMENT_MAX_ATTEMPTS`, default 3) after which the order fails and the stock
  goes back; a payment timeout job that fails unpaid orders and gives the stock back (`PAYMENT_TIMEOUT_MINUTES`, default 15,
  checked every `ORDER_TIMEOUT_POLL_SECONDS`, default 30); cancelling a `PAID` order refunds it first.
- **Idempotent checkout (closes #96):** `POST /bff/orders` needs an `Idempotency-Key`. The same key and address returns the
  first order (`200`, nothing reserved twice); the same key with another address is `422`; a checkout still running or
  already failed is `409`. Two requests at the same moment are decided by a unique constraint (Flyway V5).
- **BFF:** `POST /bff/orders/:id/pay`, `GET /bff/payments/:id` and its transactions; the checkout `Idempotency-Key` is passed
  on (the only route that does).
- **Frontend:** a payment page with the three demo outcomes, polling while a delayed payment is pending, payment history and
  "Refund order" on the order detail, and one random idempotency key per checkout attempt (kept when the outcome is unknown,
  replaced after a final answer).
- **Tests and CI:** Order 137, Payment 81 (Auth 122, Catalog 137 and Cart 72 unchanged), 89 BFF and 172 frontend tests. The
  smoke test covers pay, refund, decline then retry, a delayed payment through the webhook, a forged webhook, Payment's
  idempotency and internal key, the payment timeout, and checkout replay. Playwright has two more tests (decline then retry,
  and pay then refund). The CI smoke job shortens the payment timeout to one minute so the timeout can be tested.
- **Decision:** ADR-0009 (payments, idempotency and webhooks).
- New environment variables: `INTERNAL_API_KEY` for Payment too, and `PAYMENT_WEBHOOK_SECRET` (at least 16 characters, the
  same value in Payment and Order; both required). Optional: `PAYMENT_DELAY_SECONDS`, `PAYMENT_MAX_ATTEMPTS`,
  `PAYMENT_TIMEOUT_MINUTES`, `ORDER_TIMEOUT_POLL_SECONDS`. Add the two required ones to your local `.env`
  (for example `openssl rand -hex 24`) before `docker compose up`.

### Changed
- Checkout now requires an `Idempotency-Key` header (the frontend sends it). After checkout the customer goes to the payment
  page and the order waits in `PENDING_PAYMENT`.
- The order state `CONFIRMED` is retired; old orders became `PAID` in the migration.

### Known limitations
- A checkout that crashes midway stays "in progress" and keeps its stock reserved until a cleanup job exists (issue #97).
- Payment is a simulation: no real gateway and no real card data. Only full refunds, started by the customer. Admin-initiated
  refunds come in M6.
- Order talks to Payment with plain HTTP calls. If Payment is down, paying answers `503` and the order is unchanged; there is
  no event queue or saga yet (M7).
- One shared `INTERNAL_API_KEY` for all service-to-service calls, with no rotation. One shared webhook secret.
- CI can still fail from download limits (Maven Central `429`, Docker Hub `500`), and a few concurrency tests can be slow on a
  busy runner (issue #98 covers the downloads).
- The smoke and end-to-end tests for payments were first run in CI and not shown to fail under deliberate breakage on the
  full stack; the service tests cover the same behaviour.
- There are no emails or notifications, and after login a visitor lands on the home page.

## [0.4.0] - 2026-12-26

Milestone 4, cart and checkout: a customer can fill a cart, place an order, see it in the order history and cancel it,
and the last item in stock can never be sold twice.

### Added
- **Catalog service:** atomic stock reservation and release (one conditional `UPDATE`, so only one of two buyers of the
  last item wins), an internal API for Cart and Order that needs the `X-Internal-Key` header.
- **Cart service:** a customer's cart (product ids and quantities only; name, price and stock are read from Catalog when
  the cart is shown), add, change, remove and clear, and an internal read for Order. Customers only; visitors get `401`
  and admins `403`.
- **Order service:** checkout with a shipping address and a price snapshot per line (the total is computed with
  `BigDecimal` on the backend), order states `PENDING`, `CONFIRMED` and `CANCELLED`, paged order history, detail and
  cancel (which releases the stock). Checkout reserves stock first, then confirms, and releases the reservation if
  anything fails. Every service-to-service call has a timeout.
- **BFF:** `/bff/cart*` and `/bff/orders*` routes (the customer's token is added on the server side; no business logic).
- **Frontend:** add to cart on the product page, a cart page, a checkout form with validation and a stock-conflict
  message, an order confirmation page, order history and order detail with an inline cancel confirmation. A double click
  on "Place order" sends one request.
- **Tests and CI:** Cart 72, Order 66 and Catalog 137 tests (Auth 122 and Payment 2 unchanged), 73 BFF and 135 frontend
  tests. The smoke test now has 95 steps: access rules, a full purchase and cancel with stock checked at each step, the
  last-item race with two simultaneous checkouts, and a check that internal paths are not reachable through Nginx and
  need the right key. The first Playwright end-to-end test (register, log in, search, add to cart, check out, view the
  order, cancel) runs in its own CI job and keeps a screenshot and trace when it fails.
- **Decision:** ADR-0008 (cart, checkout and stock reservation).
- New environment variable: `INTERNAL_API_KEY` for Catalog, Cart and Order (required; the same value in all three).
  Cart and Order also need `JWT_PUBLIC_KEY` and accept `JWT_ISSUER`. Add `INTERNAL_API_KEY` to your local `.env`
  (for example `openssl rand -hex 24`) before `docker compose up`.

### Changed
- The frontend header now shows a cart link with the item count and a "My orders" link for customers.
- The smoke test waits and retries once when the BFF's login rate limit (10 register or login calls a minute) answers
  `429`.

### Known limitations
- If Order crashes after reserving stock and before saving the order, that stock stays reserved. A cleanup job comes in M7.
- One shared `INTERNAL_API_KEY` for all service-to-service calls, with no rotation.
- The JWT guard is copied into three services (Catalog, Cart, Order), and Auth has its own issuing code.
- Two simultaneous checkouts by the same customer can create two orders (no idempotency key; M5 adds them).
- Cancelling needs Catalog: if it is down, cancel answers `503` and the order stays `CONFIRMED`.
- A checkout that fails for stock is stored as a `CANCELLED` order without lines, and it shows in "My orders".
- After login a visitor lands on the home page, not back on the product they were viewing.
- There is no payment step yet (M5), and no emails or notifications.
- CI can fail from download limits (Maven Central `429`, Docker Hub `500`); there is no retry or cache fix yet.

## [0.3.0] - 2026-12-12

Milestone 3, browse the catalog: anyone can find and view products, and admins can manage them.

### Added
- **Catalog service:** a schema with 5 categories and 100 seeded products (LKR prices as `DECIMAL`, `CHECK`
  constraints, indexes on the filtered columns, checked with `EXPLAIN`); a public read API with paging, search, filters
  and sorting (page size capped at 50); a JWT guard (Catalog verifies Auth's tokens itself, and `/api/v1/admin/**`
  needs `ADMIN`); an admin API to create, update, soft delete and restore products; OpenAPI and Swagger UI.
- **BFF:** public `/bff/catalog/*` routes and admin `/bff/admin/products*` routes. Query parameters are allowlisted,
  ids must be numeric, Catalog's status and body pass through, and a Catalog outage gives a 502.
- **Frontend:** storefront list and detail pages (the search state lives in the URL, prices are formatted from the
  server's value and never calculated in the browser) and admin pages to list, add, edit, delete (with a confirm) and
  restore products.
- **Tests and CI:** 100 Catalog, 55 BFF and 84 frontend tests, and a smoke test that now also covers public browsing,
  the 401 and 403 rules on the admin products API, and an admin edit that the shop then shows.
- **Decision:** ADR-0007 (catalog data, pagination and access rules).
- New environment variables: Catalog needs `JWT_PUBLIC_KEY` (required, the same value Auth publishes) and accepts an
  optional `JWT_ISSUER`. Add `JWT_PUBLIC_KEY` to your local `.env` before `docker compose up`.

### Changed
- The visitor home page is now the product list; the logged-in customer home page placeholder is gone.
- The frontend `api()` helper supports `PUT` and `DELETE`, and every non-GET request is sent as JSON (the BFF's CSRF
  guard requires it).

### Known limitations
- No optimistic locking: when two admins edit the same product, the last save wins.
- Text search uses `LIKE '%text%'`, which cannot use an index (fine for 100 rows).
- No category management and no image upload (an image is an address); no caching, reviews or image CDN.
- Only Auth and Catalog verify tokens so far; Cart, Order and Payment get the same guard with their first real API.

## [0.2.0] - 2026-12-12

Milestone 2, identity and roles: users can register, log in and be recognised everywhere, and a customer and an admin
see different pages.

### Added
- **Auth service:** registration (always a `CUSTOMER`) and login with BCrypt; RS256 access tokens (15 minutes) and
  opaque, hashed, rotating refresh tokens (7 days) with reuse detection; logout; a first admin seeded from the
  environment; verification of access tokens with an `ADMIN` guard (401 and 403 as RFC 7807 problem details); OpenAPI
  and Swagger UI (`/v3/api-docs`, `/swagger-ui.html`).
- **BFF:** `/bff/auth/register`, `/bff/auth/login`, `/bff/auth/me`, `/bff/auth/logout` and `/bff/admin/ping`; an
  in-memory session in an HttpOnly, SameSite=Lax cookie with idle (30 min) and absolute (8 h) timeouts; automatic
  access-token refresh; a CSRF guard (matching `Origin` and a JSON body); rate limiting on login and register.
- **Frontend:** `react-router`, login and register pages, a placeholder home page per role, and route guards (a
  convenience: the BFF and the services enforce roles).
- **Tests and CI:** 122 Auth tests (including an attack-surface suite), 36 BFF tests, 22 frontend tests, and
  `scripts/smoke-test.sh`, which CI runs against the whole stack (register, login, 403 for a customer on the admin API,
  200 for the seeded admin, logout, CSRF guard).
- **Decisions:** ADR-0005 (token design and signing keys) and ADR-0006 (BFF session, CSRF and Nginx as reverse proxy).
- New environment variables: `JWT_PRIVATE_KEY`, `JWT_PUBLIC_KEY` (required), `INITIAL_ADMIN_EMAIL`,
  `INITIAL_ADMIN_PASSWORD` (optional) and the BFF's `PUBLIC_ORIGIN`, `COOKIE_SECURE`, `SESSION_IDLE_MINUTES`,
  `SESSION_ABSOLUTE_HOURS`, `RATE_LIMIT_MAX`. See `.env.example` and the service READMEs.

### Changed
- Access tokens must now carry an expiry. A test found that a validly signed token without `exp` was accepted.
- The session route is `GET /bff/auth/me` (the roadmap had said `GET /bff/me`).

### Known limitations
- Sessions live in BFF memory, so a BFF restart logs everyone out (Redis in M7).
- An access token stays valid for its 15 minutes after a user is demoted or deleted.
- The session cookie has no `Secure` flag until HTTPS (M8).
- Only the Auth service verifies tokens so far; the other four services get the same guard when they get real APIs.
- No password reset, email verification or social login.

## [0.1.0] - 2026-12-06

Milestone 1, the walking skeleton: the whole architecture runs end to end with no business features yet.

### Added
- Five Spring Boot 4.2 services (auth, catalog, cart, order, payment) on Java 25, each with `GET /health`, a Flyway
  baseline migration, two tests (web layer, and Flyway against MySQL with Testcontainers) and a multi-stage Dockerfile.
- MySQL 8.4 with one database and one user per service; each user can only use its own database.
- Node.js 24 BFF (Express 5, TypeScript) with `GET /bff/status`, which pings every service and reports UP or DOWN.
- React 19 page "System status" (Vite, Tailwind 4) that shows the BFF's answer, served by Nginx.
- `docker compose up --build` starts everything; only the frontend is published.
- GitHub Actions CI on every pull request: Maven build and tests per service, typecheck, tests and build for the BFF and
  frontend, and a Compose smoke test.

### Changed
- Documentation: Spring Boot version moved from 4.0 to 4.2 (ADR-0004 amendment); ADR-0001 to 0003 accepted;
  commits made with Claude's help carry a `Co-Authored-By` trailer.

### Known limitations
- The Java services have no Docker healthchecks (their image has no curl or wget); the BFF reports their state.
- No branch protection on `main` yet.
- No authentication, caching or messaging (planned for later milestones).

### Added
- Project documentation: vision, requirements, architecture, roadmap, learning plan, first architecture decisions.
