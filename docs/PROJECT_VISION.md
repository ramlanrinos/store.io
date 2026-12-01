# Project vision

## What store.io is
A modern, mobile-responsive e-commerce platform built with a microservices architecture and a Node.js
backend-for-frontend (BFF). It is built the way a real product team would build it: start with the smallest working
system, release it, then grow it one milestone at a time.

## Purpose
store.io is a practical learning project for a final-year Computer Engineering undergraduate. The purpose is to learn
the complete process of full-stack development with good practices:

- **Full-stack development:** React + TypeScript frontend, Node.js BFF, Spring Boot services, MySQL.
- **Architecture and design patterns:** layered services, DTOs, repositories, strategy where it fits.
- **System design:** data ownership, caching, messaging, sagas, resilience, scaling.
- **Security:** authentication, authorization, secure sessions, input validation, secrets, threat modelling.
- **Testing:** unit, integration and end-to-end.
- **DevOps:** Git workflow, CI/CD, containers, deployment, monitoring.

Success is **not** the number of lines written or features shipped. It is how much of the system the author can
explain, modify, debug and rebuild independently. The result should also work as a portfolio project that can be
demonstrated live and defended in a technical interview.

## Guiding principles
| Principle | In practice |
|---|---|
| Simple first | Each feature starts as the smallest version that works end to end; improvements come later |
| Every milestone ships | Each milestone ends in a working, tagged release |
| Technology on demand | A tool is added only when a real problem appears (Redis only after measuring a slow query) |
| Measure, then improve | Build simple, record limits, improve, compare numbers |
| Quality is not a phase | Tests, security, CI and docs start in milestone 1 |
| Understand before moving on | Learn → design → discuss → approve → implement → test → understand → document → commit |

## Scope
**In the store MVP (release v1.0.0):**
- Register, log in, log out; roles `CUSTOMER` and `ADMIN` (visitors are unauthenticated users, not a role)
- Browse, search, filter, sort and paginate products (100 seeded products, prices in LKR)
- Cart, checkout, order history
- Simulated payment gateway (success, failure, delayed, refund)
- Admin area in the same app: products, stock, orders, users
- Light and dark theme, mobile-responsive layout

**Backlog (after the MVP, one at a time):** wishlist · ratings and verified-purchase reviews · coupons and promotions ·
notifications · shipping and delivery tracking · sales analytics.

**Out of scope:** real payments or real card data, multiple currencies (everything is LKR), multi-vendor marketplace,
native mobile apps.

## Key decisions (see `docs/decisions/`)
1. Microservices from the start, built as thin walking skeletons in M1 (ADR-0001)
2. A Node.js BFF owns the browser session and response aggregation, with no business logic (ADR-0002)
3. One React app for storefront and admin, with role-based routing (ADR-0003)

## How the work is done
Every step follows the approval gate in `CLAUDE.md`: the assistant drafts, the author reviews and approves, then it is
implemented, tested, explained, documented and committed. Each milestone closes with a short self-check: can the author
redraw the architecture, walk one request through every layer, and explain why each decision was made?
