# store.io

A mobile-responsive e-commerce platform built as a **full-stack engineering and DevOps learning project**.
It uses a microservices architecture with a Node.js backend-for-frontend (BFF), and is developed in small milestones,
each ending in a working release.

> Status: **Milestone 5 done (v0.5.0): a customer can fill a cart, place an order, pay with a simulated gateway (success, decline, delayed) and get a refund.** See [ROADMAP.md](ROADMAP.md) for what comes next.

## Architecture at a glance

```
Browser (React) → Nginx → Node.js BFF → Auth | Catalog | Cart | Order | Payment (Spring Boot)
                                          each with its own MySQL database
```

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## Tech stack (introduced gradually)

React · TypeScript · Vite · Tailwind CSS · Node.js + Express (BFF) · Java + Spring Boot · MySQL + Flyway ·
Docker + Compose · GitHub Actions. Later: Redis, RabbitMQ, Prometheus + Grafana, Kubernetes.
The milestone in which each technology arrives is listed in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Run locally

Needs Docker with Compose v2. Nothing else (no Java or Node install) is needed to run the system.
```bash
cp .env.example .env        # then replace every "change-me" with your own value; .env is never committed
docker compose up --build
```
The first build is slow (five Java images). When it settles:

| What | URL |
|---|---|
| The app (System status page) | http://localhost:8080 |
| Status as JSON | http://localhost:8080/bff/status |

Only the frontend is published to the network; the BFF and the services are reachable only inside Compose.
Stop with `docker compose down` (add `-v` to also delete the database data).
Port 8080 or 3306 already used on your machine? Set `FRONTEND_PORT` or `MYSQL_HOST_PORT` in `.env`.
More detail: [infrastructure/docker/README.md](infrastructure/docker/README.md).

## End-to-end test (browser)
`e2e/` holds a Playwright test that buys a product in a real browser against the running stack (register, browse, add to
cart, check out, see the order, cancel it). See [e2e/README.md](e2e/README.md) for how to run it and read a failure trace.
In CI it is the job `e2e test (Playwright)`.

## Smoke test
`scripts/smoke-test.sh` uses the running stack like a browser would. It needs only `bash` and `curl`. It checks:
- **Auth:** it registers a customer, logs in, checks `/me`, checks that a customer gets `403` and the seeded admin `200` on
  the admin API, logs out, and checks the CSRF guard.
- **Catalog:** public browsing (categories, the product list, the page-size cap, search, detail, bad input and unknown ids),
  that a visitor gets `401` and a customer `403` on the admin products API, and that an admin can create, rename, delete and
  restore a product while the shop shows each change. The test product is left deleted at the end.
- **Cart and orders (M4):** that visitors get `401` and admins `403` on the cart and orders; that a customer can add to the cart,
  see a total computed by the backend, check out (an empty address and an empty cart are refused), see the order in the
  history and detail, and cancel it, with the stock going down and coming back; that another customer gets `404` on that order;
  and the **last-item case**: two customers check out at the same moment for the last unit and exactly one gets it
  (`201`) while the other gets `409` "Insufficient stock". It uses its own test products and cancels its test orders.
- **Payments (M5):** pay with Success (order `PAID`, payment `SUCCEEDED`, a second pay is `409`); refund (order and payment
  `REFUNDED`); a declined payment then a successful retry on the same order; a delayed payment that becomes `PAID` through
  the signed webhook; a forged webhook with a wrong signature is refused (`401`) and changes nothing; the same payment
  request sent to Payment twice charges once (`201`, then `200` with the same payment; another amount under the same key is
  `422`); Payment needs the internal key; and an unpaid order fails after the payment timeout and gives its stock back.
  The timeout check runs only when `SMOKE_TIMEOUT_WAIT` (seconds) is set and the stack was started with
  `PAYMENT_TIMEOUT_MINUTES=1 ORDER_TIMEOUT_POLL_SECONDS=5`, as CI does; otherwise it prints `SKIP`.
- **Exposure:** that only Nginx is public (the BFF port and the services' API docs are not reachable), that the internal Cart,
  Catalog and Order paths cannot be reached through Nginx, and that Cart and Catalog answer `401` to a missing or wrong
  `X-Internal-Key`. A browser can never reach a service, so that last check calls the services from inside the Compose
  network with `docker compose exec` (it prints `SKIP` if Compose is not available; set `COMPOSE="docker compose -p name --env-file file"` if you started the stack that way).
```bash
# .env must contain JWT_PRIVATE_KEY / JWT_PUBLIC_KEY (see services/auth-service/README.md), INTERNAL_API_KEY and PAYMENT_WEBHOOK_SECRET (both: openssl rand -hex 24) and the seeded admin:
#   INITIAL_ADMIN_EMAIL=admin@example.com
#   INITIAL_ADMIN_PASSWORD=choose-a-password-1
docker compose up --build -d
INITIAL_ADMIN_EMAIL=admin@example.com INITIAL_ADMIN_PASSWORD=choose-a-password-1 ./scripts/smoke-test.sh
```
It prints `PASS` or `FAIL` for each step and exits with `1` if any step failed. The BFF allows 10 register/login calls per minute per address and one run uses about 8, so a second run within the same minute waits (about 60 seconds) for the limit to reset. In CI the admin is created with a random
password for the job and discarded afterwards.

## Continuous integration

`.github/workflows/ci.yml` runs on every pull request and on every push to `main`:
- each Spring Boot service: `./mvnw verify` (includes the Flyway test with Testcontainers)
- BFF and frontend: typecheck, tests and build
- a smoke test that runs `docker compose up --build`, waits until all five services are UP through the BFF, and then runs
  `scripts/smoke-test.sh` (see below)
- an end-to-end test: a fresh stack, then a Playwright test in Chromium that buys a product (see `e2e/README.md`)

A pull request is merged only when these checks are green.

## Documentation

| Document | Purpose |
|---|---|
| [ROADMAP.md](ROADMAP.md) | Milestones M1–M8, scope and status |
| [CHANGELOG.md](CHANGELOG.md) | What changed in each release |
| [CLAUDE.md](CLAUDE.md) | Working rules for the AI assistant |
| [docs/PROJECT_VISION.md](docs/PROJECT_VISION.md) | Goals, principles, MVP and backlog |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | Functional and non-functional requirements |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | System design, services, BFF, security flow |
| [docs/LEARNING_PLAN.md](docs/LEARNING_PLAN.md) | Concepts and self-checks per milestone |
| [docs/decisions/](docs/decisions/) | Architecture decision records (ADRs) |
| [docs/learning-notes/](docs/learning-notes/) | Notes written at the end of each milestone |

## Contributing workflow

Feature branch from `main` → small commits → pull request with tests → CI green → merge. See [CLAUDE.md](CLAUDE.md)
for the full rules.
