# ADR-0001: Microservices from the start

- **Status:** Proposed (becomes Accepted on approval)
- **Date:** 2026-12

## Context
store.io is a learning project whose purpose includes understanding distributed systems. A modular monolith would be
simpler to start, but the author wants to learn service boundaries, data ownership, inter-service communication and
failure handling from the beginning.

## Decision
Build five Spring Boot services from milestone 1: Auth, Catalog, Cart, Order and Payment. Each owns its own MySQL
database (separate database and user on one server). Milestone 1 creates all five as thin walking skeletons (health
endpoint, Flyway baseline, one test). Real features are added to each service in the milestone that needs it.

## Alternatives considered
- **Modular monolith first, split later:** much less setup, but hides the distributed problems the author wants to learn.
- **Two services first (Auth + Catalog):** smaller start, but delays learning cross-service calls between cart, order and payment.

## Consequences
- (+) Learn data ownership, API contracts, service-to-service calls and failure handling early.
- (−) Higher initial setup cost (five builds, five databases, Compose complexity).
- (−) Cross-service operations (checkout) need care: synchronous calls first, saga and outbox later (M7).
- Mitigation: one shared template for the skeletons; thin services; no features before their milestone.
