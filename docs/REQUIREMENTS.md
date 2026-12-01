# Requirements

Functional requirements are grouped by the milestone that delivers them. Each has an ID (`FR-<milestone>-<n>`) and
acceptance criteria. Requirements for later milestones stay short until that milestone is planned in detail.

Actors: **Visitor** (not logged in), **Customer** (`CUSTOMER` role), **Admin** (`ADMIN` role).
Currency: LKR everywhere.

## Functional requirements

### M1 — Walking skeleton
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M1-01 | Every service exposes a health endpoint | `GET /health` returns 200 and the service name |
| FR-M1-02 | The BFF can reach every service | A status endpoint reports up/down per service |
| FR-M1-03 | The React shell shows service status | The page lists the five services with their status |
| FR-M1-04 | The whole system starts with one command | `docker compose up` on a fresh clone starts all containers |

### M2 — Identity and roles
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M2-01 | A visitor can register | Valid email + password creates a `CUSTOMER`; duplicate email is rejected; weak password is rejected |
| FR-M2-02 | A user can log in and out | Correct credentials start a session (HttpOnly cookie); logout ends it |
| FR-M2-03 | Sessions are refreshed safely | An expired access token is renewed without re-login; a revoked refresh token is refused |
| FR-M2-04 | The app knows who is logged in | `GET /bff/me` returns the user and role, or 401 |
| FR-M2-05 | Users land on the right page by role | `ADMIN` goes to `/admin`, `CUSTOMER` to `/` |
| FR-M2-06 | Roles are enforced on the backend | A customer calling an admin API receives 403 |
| FR-M2-07 | The first admin exists without public registration | Seeded admin; password from environment; public registration never creates an admin |

### M3 — Browse the catalog
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M3-01 | Anyone can list products | Paged results (default 12 per page), no login required |
| FR-M3-02 | Search, filter and sort | Search by name; filter by category, brand, price range; sort by price, newest, rating |
| FR-M3-03 | View a product | Detail page with description, price, discount, images, stock status |
| FR-M3-04 | Admin manages products | Create, update, soft-delete; changes appear in the storefront |
| FR-M3-05 | The catalog has sample data | 100 products (20 per category) are created by a repeatable seed |

### M4 — Cart and checkout
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M4-01 | A customer manages a cart | Add, change quantity, remove; cart persists across logins |
| FR-M4-02 | A customer checks out | Enter delivery address, see summary, place order |
| FR-M4-03 | Orders keep a price snapshot | Editing a product later does not change past orders |
| FR-M4-04 | Stock is protected | The last item cannot be bought by two customers; stock never goes below zero |
| FR-M4-05 | A customer sees their orders | History list and detail for own orders only |

### M5 — Demo payments
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M5-01 | Pay through the simulated gateway | Success, failure and delayed outcomes are all possible |
| FR-M5-02 | No duplicate charges | The same payment request sent twice is charged once |
| FR-M5-03 | Failed or timed-out payments release stock | Order is cancelled and stock restored |
| FR-M5-04 | Refunds and history | Admin can refund; transaction history is visible |

### M6 — Admin area and polish
| ID | Requirement | Acceptance criteria |
|---|---|---|
| FR-M6-01 | Admin dashboard | Revenue, order counts, customers, low-stock list |
| FR-M6-02 | Admin processes orders | Status updates follow the allowed transitions only |
| FR-M6-03 | Admin manages users | View customers, change account status (active/locked) |
| FR-M6-04 | Admin actions are audited | Who did what and when is recorded |
| FR-M6-05 | Light and dark theme, responsive layout | Usable on phone and desktop in both themes |

### M7–M8
Reliability, caching, messaging, deployment and monitoring requirements are defined when M7 starts. Their goals are in `ROADMAP.md`.

## Non-functional requirements
Targets are starting points; they are measured and adjusted (this is part of the learning).

| Area | Requirement |
|---|---|
| Security | Passwords hashed with BCrypt/Argon2; no tokens in `localStorage`; backend authorization on every endpoint; no secrets in Git |
| Data integrity | Money stored as `DECIMAL`, calculated with `BigDecimal` on the backend; schema changes only through Flyway migrations |
| Performance | Product list responds in under 300 ms (p95) at 100 products; re-measured with a larger generated data set in M7 |
| Pagination | No endpoint returns an unbounded list |
| Reliability (from M5) | Repeating a payment or order request must not create duplicates |
| Resilience (M7) | Stopping one service must not corrupt orders |
| Usability | Mobile-responsive; light and dark theme; keyboard-usable forms |
| Maintainability | Layered services, DTOs, tests for every feature, CI green before merge |
| Observability | Request ID passed through every hop and included in logs; health endpoints on every service |
| Portability | Whole system runs locally with `docker compose up` |
