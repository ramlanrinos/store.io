# Architecture

Status: draft for approval. Updated at the end of each milestone. Decisions behind it are in `docs/decisions/`.

## 1. Overview

```
 Visitors / Customers / Admins (one React app, desktop and mobile)
                         │  HTTPS
                    ┌────▼─────┐
                    │  Nginx   │  reverse proxy, serves the React build
                    └────┬─────┘
                         │  /bff/*
                    ┌────▼─────┐
                    │ Node BFF │  session cookie · aggregation · response shaping
                    └────┬─────┘
        internal network only (not reachable from outside)
   ┌────────┬────────┬───┴────┬────────┬─────────┐
   │ Auth   │Catalog │  Cart  │ Order  │ Payment │   Spring Boot services
   └───┬────┴───┬────┴───┬────┴───┬────┴────┬────┘
    auth_db  catalog_db cart_db  order_db payment_db     one MySQL server, separate DBs
```

Only Nginx is exposed publicly. Redis and RabbitMQ are added in M7 when there is a measured reason.

## 2. Services

| Service | Owns (own database) | First real work |
|---|---|---|
| Auth | users, roles, password hashes, refresh tokens | M2 |
| Catalog | categories, products, prices, stock quantity | M3 |
| Cart | each customer's cart items | M4 |
| Order | orders, order items (with price snapshot), status history | M4 |
| Payment | payment attempts, refunds, transaction records | M5 |

All five exist as thin walking skeletons from M1 (health endpoint, own database, Flyway baseline, one test) and gain
real features in the milestone listed above.

**Data ownership rules**
- One MySQL server, a separate database and a separate database user per service.
- A service never reads another service's tables; it calls that service's API.
- Orders store a **price snapshot** (product name and price at purchase) so history never changes.
- **Stock lives in Catalog** (a stock column updated in a database transaction). It may be split into an Inventory service later if there is a reason.

**Layering inside each service:** Controller → Service → Repository → Database. DTOs at API boundaries, global
exception handling, Flyway migrations for every schema change.

## 3. The BFF

A Node.js + Express + TypeScript server that exists only to serve the React app.

| The BFF owns | The BFF does not own |
|---|---|
| The browser session: stores access/refresh tokens server side, gives the browser only an HttpOnly, Secure, SameSite cookie | Business rules (pricing, stock checks, order states, payment logic) |
| Aggregation: one request such as `GET /bff/cart` fetches Cart + Catalog data and merges it | A database (only a session store, in memory first, Redis later) |
| Response shaping for each screen | Being the only security layer: services verify the JWT and role themselves |
| CSRF checks, rate limiting, request IDs, timeouts, retries, consistent error format | |

Public paths use the prefix `/bff/…` (routed by Nginx). Service paths are internal and use `/api/v1/…`.

## 4. Authentication and authorization

1. React posts credentials to the BFF, which forwards them to Auth.
2. Auth verifies them and returns a short-lived **access token (JWT)** and a **refresh token**.
3. The BFF stores both and sets an HttpOnly session cookie. JavaScript in the browser never sees a token.
4. Later requests carry only the cookie; the BFF adds the JWT when calling a service.
5. Each service verifies the JWT signature and the user's role before acting.

- JWTs are signed with Auth's **private key**; other services verify with the **public key** (no shared secret copied around).
- Refresh tokens are stored (hashed) in Auth so they can be revoked.
- Roles: `CUSTOMER`, `ADMIN`. Visitors are unauthenticated. Public registration always creates `CUSTOMER`; the first admin is created by a seed with a password from an environment variable.
- Account status (active/locked) is separate from role. Admin actions are audit-logged (from M6).
- **Role-based redirect:** after login React calls `GET /bff/me`; `ADMIN` → `/admin`, `CUSTOMER` → `/`. Admin routes are lazy-loaded. This is convenience only; enforcement is in the BFF and services.

## 5. Service communication

- **M1–M6:** synchronous REST between services, with timeouts.
- **M7:** events through RabbitMQ with the transactional outbox, a saga for order + payment + stock, retries and a circuit breaker.
- Every request carries a request ID that is logged by every hop.

## 6. Technology and when it arrives

| Technology | Purpose | Arrives |
|---|---|---|
| React, TypeScript, Vite, Tailwind CSS | Storefront and admin UI, light/dark theme | M1 |
| Java + Spring Boot, Spring Data JPA | The five services | M1 |
| Node.js + Express + TypeScript | The BFF | M1 |
| MySQL + Flyway | Service-owned databases, versioned migrations | M1 |
| Docker + Docker Compose | Run everything locally | M1 |
| Git, GitHub, GitHub Actions | Version control, PRs, CI | M1 |
| JUnit, Mockito, Testcontainers, Vitest | Unit and integration tests | M1 onward |
| Spring Security + JWT, Swagger/OpenAPI | Authentication, API docs | M2 |
| Nginx | Reverse proxy (HTTPS in M8) | M2 |
| Playwright | End-to-end tests | M4 |
| Redis | Caching, session/token store (only after measuring) | M7 |
| RabbitMQ | Events, outbox, async work | M7 |
| Prometheus, Grafana, k6 | Monitoring, load testing | M7–M8 |
| Linux VM, CD pipeline, then Kubernetes | Deployment | M8 |

## 7. Repository layout (monorepo)

```
store.io/
├── frontend/            React app (storefront + admin)
├── bff/                 Node.js BFF
├── services/
│   ├── auth-service/  catalog-service/  cart-service/  order-service/  payment-service/
├── infrastructure/      docker, nginx, (later) kubernetes, monitoring
├── database/seed-data/  seed files
├── tests/               integration, end-to-end, performance
├── docs/                this documentation, decisions/, learning-notes/
├── .github/             workflows, PR template
├── docker-compose.yml  .env.example
└── README.md  ROADMAP.md  CHANGELOG.md  CLAUDE.md
```
Folders are created when a milestone first needs them, not all in advance.

## 8. Conventions

- API paths versioned (`/api/v1`); errors use RFC 7807 problem details; list endpoints always paginate.
- Money is LKR, `DECIMAL` in MySQL, `BigDecimal` in Java, totals computed on the backend.
- Order states (M5): PENDING (internal, before stock is reserved) → PENDING_PAYMENT → PAID / FAILED / CANCELLED; PAID → REFUNDED. `CONFIRMED` (M4) is retired. Only listed transitions are allowed (ADR-0009).
- Detailed schemas (`DATABASE_DESIGN.md`), endpoint lists (`API_DESIGN.md`) and the threat model (`SECURITY.md`) are written in the milestone that builds them.
