# Learning plan

Each milestone lists what to learn, how it is practised in store.io, and self-check questions. The milestone is only
complete when the author can answer the questions without notes. After each milestone, write a short note in
`docs/learning-notes/` (file name `M<n>-<topic>.md`): what was built, what was hard, what was learned, open questions.

Method: learn the concept → design → discuss → approve → implement → test → understand → document → commit.

## M1 — Walking skeleton
**Concepts:** monorepo layout · Maven and npm builds · Spring Boot basics · Dockerfiles, images, containers · Compose networking and volumes · Flyway · health checks · CI basics · Git branching and PRs.
**Self-check**
1. What does each container in `docker compose up` do, and how do they find each other?
2. Why does each service have its own database?
3. What happens in CI when a test fails on a pull request?

## M2 — Identity and roles
**Concepts:** password hashing · JWT structure and signing (private/public key) · access vs refresh tokens · cookies (HttpOnly, Secure, SameSite) vs localStorage · CSRF · CORS · RBAC · Spring Security filter chain · reverse proxy.
**Self-check**
1. Why is a JWT in `localStorage` risky, and how does the BFF cookie approach help?
2. How does the Catalog service know a request is from an admin without calling Auth?
3. Why must roles be checked on the backend if React already redirects?

## M3 — Browse the catalog
**Concepts:** SQL joins, filtering, sorting · indexes and `EXPLAIN` · REST design · pagination (offset vs keyset) · soft delete · seed data · React data fetching and state · forms and validation.
**Self-check**
1. Why paginate on the server, not in React?
2. Which index speeds up the product search, and how can you prove it?
3. Why is money stored as `DECIMAL` and not `double`?

## M4 — Cart and checkout
**Concepts:** service-to-service calls · timeouts · database transactions · isolation and locking · concurrency (two buyers, last item) · price snapshot · state machines · end-to-end testing with Playwright.
**Self-check**
1. What exactly stops two customers buying the last item?
2. What happens to an order if Catalog is down during checkout?
3. Why does an order copy the product price instead of referencing it?

## M5 — Demo payments
**Concepts:** payment flow and webhooks · idempotency keys · strategy pattern · extended state machine · handling partial failure · releasing stock on failure/timeout.
**Self-check**
1. How does the same payment request sent twice charge only once?
2. What if the webhook arrives before the order is saved?
3. Which order status transitions are illegal, and where is that enforced?

## M6 — Admin area and polish
**Concepts:** role-based UI and lazy-loaded routes · aggregate queries for dashboards · audit logging · responsive design · accessibility basics · threat modelling.
**Self-check**
1. List three ways an attacker could reach an admin function and what blocks each.
2. How does the dashboard get revenue without reading the Payment database directly?
3. What does the audit log record, and who can read it?

## M7 — Reliability and scale
**Concepts:** load testing and benchmarking · caching and invalidation · message queues · event-driven design · transactional outbox · saga · eventual consistency · retries and circuit breaker · fault tolerance.
**Self-check**
1. What were the numbers before and after Redis, and why did they change?
2. What does the outbox solve that "save, then publish" does not?
3. What happens to an in-flight order if Payment crashes mid-saga?

## M8 — Deploy and operate
**Concepts:** Linux basics · networking · CD and rollback · environments (dev/staging/prod) · HTTPS · metrics and dashboards · backups and restore · what Kubernetes solves that Compose does not.
**Self-check**
1. How does a push to `main` become a running release, and how do you roll it back?
2. Which three metrics would tell you the shop is unhealthy?
3. Have you restored a backup into a clean database, and how long did it take?

## Final checklist (evidence, not ticks)
- [ ] I can draw the architecture and walk one request through every layer without notes
- [ ] I can add a new endpoint in a service and expose it through the BFF to React alone
- [ ] I can explain the auth flow and the security choices in an interview
- [ ] I can explain each ADR and its trade-offs
- [ ] I can deploy, monitor and troubleshoot the system
