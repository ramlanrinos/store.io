# ADR-0003: One React app with role-based routing

- **Status:** Proposed (becomes Accepted on approval)
- **Date:** 2026-12

## Context
The system has a customer storefront and an admin area. They could be two separate frontend apps or one.

## Decision
Build a single React + TypeScript application. After login the app calls `GET /bff/me` and redirects by role:
`ADMIN` → `/admin`, `CUSTOMER` → `/`. Admin routes are lazy-loaded so customers never download admin code. Route
guards hide pages the user cannot use.

The redirect and guards are **convenience only**. Authorization is always enforced in the BFF and in every service.

## Alternatives considered
- **Separate admin app:** stronger separation and independent deployment, but a second build, deployment and design system for little learning gain at this stage.

## Consequences
- (+) One codebase, shared components and theme, one deployment.
- (−) Admin code ships in the same repository and build (mitigated by lazy loading; it is not a security boundary).
- Revisit if the admin area grows large enough to justify separate deployment.
