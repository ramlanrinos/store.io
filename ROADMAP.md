# Roadmap

Progress is by completed milestones and explicit approval, not fixed dates. Each milestone is a small release with a
working MVP. Testing, security, CI and documentation apply to every milestone. A milestone is finished only when its
"done when" check passes and the author approves moving on.

Status legend: ⬜ not started · 🟦 in progress · ✅ done

**Current milestone: M6 — Admin area and polish (🟦 in progress). M5 is done (v0.5.0).**

---

## M1 — Walking skeleton → v0.1.0 ✅
**Goal:** prove the whole architecture runs end to end before building any real feature.
- [x] Monorepo layout, README, `.gitignore`, `.env.example`, PR template
- [x] Five Spring Boot services (auth, catalog, cart, order, payment), each with its own database, Flyway baseline, `/health` endpoint and one test — **5/5 done** ✅
- [x] Node.js BFF that forwards a ping to each service ✅
- [x] React shell page that shows each service's status ✅
- [x] `docker compose up` starts everything ✅
- [x] GitHub Actions: build and test on every pull request ✅

**Not yet:** business features, authentication, caching, messaging.
**Done when:** a fresh clone runs with one command, CI is green, and all five services answer through the BFF.

## M2 — Identity and roles → v0.2.0 ✅
**Goal:** users can register, log in and be recognised everywhere.
- [x] Register, login, logout, token refresh (Auth Service, JWT) ✅
- [x] BFF session cookie (HttpOnly) and `GET /bff/auth/me` ✅
- [x] Roles `CUSTOMER` / `ADMIN`, seeded admin account, role-based redirect in React ✅
- [x] Route guards in BFF and the Auth service (the other services get theirs with their first real API) · the existing Nginx stays the reverse proxy (ADR-0006) ✅
- [x] Swagger/OpenAPI for Auth · security tests ✅

**Not yet:** password reset, email verification, social login.
**Done when:** customer and admin land on different pages, a customer calling an admin API gets 403, auth tests pass.

## M3 — Browse the catalog → v0.3.0 ✅
**Goal:** anyone can find and view products; admins can manage them.
- [x] 100 seeded products in 5 categories (LKR prices) ✅
- [x] Server-side pagination, search, filters, sorting · product detail page ✅
- [x] Admin create / update / soft-delete products ✅
- [x] Database indexes on filtered columns ✅

**Not yet:** image CDN, caching, reviews.
**Done when:** visitors browse and search, admin edits a product and the change is visible, list endpoints always return pages.

## M4 — Cart and checkout (first sellable store) → v0.4.0 ✅
**Goal:** a customer can put products in a cart and place an order.
- [x] Cart add / update / remove ✅
- [x] Checkout form (address, summary) · Order created with price snapshot ✅
- [x] Stock reduced inside a database transaction ✅
- [x] Order history and detail · simple order states (PENDING, CONFIRMED, CANCELLED) ✅
- [x] First Playwright end-to-end test ✅

**Not yet:** real payment step, notifications, async messaging.
**Done when:** a customer completes a purchase, the last item cannot be sold twice, the flow is covered by an e2e test.

## M5 — Demo payments → v0.5.0 ✅
**Goal:** checkout goes through a simulated payment gateway that behaves like a real one.
- [x] Payment Service: success, failure and delayed outcomes (demo scenarios, no card data) · signed simulated webhook to Order ✅
- [x] Idempotency keys against duplicate charges (and duplicate checkouts) · refunds and transaction history ✅
- [x] Order states extended (PENDING_PAYMENT, PAID, FAILED, REFUNDED) · stock released on failure or timeout ✅

**Not yet:** real gateway (Stripe test mode may come later as an extra), admin-initiated refunds (M6). No real card data, ever.
**Done when:** pay, fail, retry and refund all work, and sending the same payment request twice charges once.

## M6 — Admin area and polish → MVP v1.0.0 🟦
**Goal:** the shop can be operated, and the UI is presentable on any device.
- [ ] Admin dashboard (orders, revenue, customers, low stock) built from per-service summaries · order processing (PROCESSING → SHIPPED → DELIVERED) and admin refunds
- [ ] User management (lock and unlock) · audit log of admin actions, kept in each service
- [ ] Light/dark theme · mobile-responsive layouts · error and empty states
- [ ] Security review and threat model (`docs/SECURITY.md`)

**Not yet:** backlog features, caching and load tests (M7).
**Done when:** a full shop-to-admin demo works on desktop and phone, and the security checklist is reviewed.

## M7 — Reliability and scale → v1.1.0 ⬜
**Goal:** faster and more resilient, with measurements to prove it.
- [ ] Load-test the simple version, then add Redis caching and compare the numbers
- [ ] RabbitMQ events with the transactional outbox · saga for order + payment + stock
- [ ] Retries, timeouts, circuit breaker · failure simulations

**Not yet:** extra services (Inventory, Notification) unless a clear need appears.
**Done when:** recorded before/after numbers for at least one optimisation, and killing one service does not corrupt orders.

## M8 — Deploy and operate → v1.2.0 ⬜
**Goal:** run store.io like a real product.
- [ ] Docker images published by CI · automated deployment to a Linux VM with HTTPS
- [ ] Staging and production configuration
- [ ] Prometheus + Grafana dashboards · database backup and restore
- [ ] Optional: Kubernetes migration

**Not yet:** Terraform, centralised logging, tracing (optional extras).
**Done when:** a push to `main` deploys a tested release, a dashboard shows live metrics, a backup has been restored.

---

## Backlog (frozen until MVP v1.0.0)
Wishlist · ratings and verified-purchase reviews · coupons and promotions · email/order notifications ·
shipping and delivery tracking · sales analytics · Inventory service · image storage/CDN · feature flags ·
Terraform · centralised logging (Loki) · distributed tracing.
New ideas become GitHub issues (after approval), not code.
