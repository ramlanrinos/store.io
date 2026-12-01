# ADR-0002: Node.js BFF owns the session and aggregation

- **Status:** Proposed (becomes Accepted on approval)
- **Date:** 2026-12

## Context
The React app would otherwise call every microservice directly: it would need all service addresses, make several
calls per screen, handle each service's errors, and store JWTs in the browser where XSS can read them.

## Decision
Use a Node.js + Express + TypeScript Backend-for-Frontend as the only backend the browser talks to (behind Nginx).
The BFF:
- holds the user's tokens server side and gives the browser only an HttpOnly, Secure, SameSite cookie;
- aggregates data from several services into one response per screen and shapes it for the UI;
- applies CSRF checks, rate limiting, request IDs, timeouts and a consistent error format.

The BFF contains **no business logic** and has no database (only a session store). Services still verify JWTs and
roles themselves; the BFF is not the only security layer.

## Alternatives considered
- **React calls services directly:** simple, but exposes services and puts tokens in the browser.
- **API gateway only (e.g. Spring Cloud Gateway):** good for routing and auth, but does not give the screen-specific aggregation the author wants to learn.
- **BFF holding business logic:** fewer hops, but breaks service ownership and makes the BFF a hidden monolith.

## Consequences
- (+) Tokens never reach browser JavaScript; the frontend has one simple API; aggregation logic is in one place.
- (−) One more hop and a second language (TypeScript) to maintain.
- (−) The BFF is a single point of failure and can drift towards business logic; mitigated by review (every PR touching the BFF checks the "no business logic" rule).
- Session store is in memory first; moves to Redis when the BFF runs more than one instance (M7).
