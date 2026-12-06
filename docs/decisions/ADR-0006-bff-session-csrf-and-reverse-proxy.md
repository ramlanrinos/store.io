# ADR-0006: BFF session, CSRF protection and Nginx as reverse proxy

- **Status:** Accepted
- **Date:** 2026-12

## Context
ADR-0002 says the BFF holds tokens server side and gives the browser only a cookie. M2 must define what the
session looks like, how cookie-based requests are protected from CSRF, and which component acts as the reverse
proxy.

## Decision
- **Session:** after login the BFF creates a random session id (at least 128 bits from a secure random source),
  stores `{access token, refresh token, user id, role}` in an **in-memory store** keyed by that id, and sets it
  as a cookie: `HttpOnly; SameSite=Lax; Path=/`, plus `Secure` when served over HTTPS (M8). Idle and absolute
  timeouts apply. Logout deletes the session and revokes the refresh token in Auth.
- **Refresh:** when the access token is about to expire, the BFF refreshes it itself. The browser never sees
  either token.
- **CSRF:** the cookie is `SameSite=Lax`, and the BFF also rejects state-changing requests (POST, PUT, PATCH,
  DELETE) whose `Origin` header is missing or does not match the site, and requires `Content-Type: application/json`.
- **Rate limiting:** login and register are rate limited per IP in the BFF.
- **Reverse proxy:** the Nginx already inside the frontend container stays the single public entry point: it
  serves the React app and forwards `/bff/` to the BFF. No separate gateway container in M2. HTTPS and a
  dedicated proxy can come in M8.
- **Roles:** the BFF forwards the access token to services; roles are enforced by the BFF (routes) **and** by
  each service. Frontend redirects are convenience only.

## Alternatives considered
- **Token in `localStorage` or a JS-readable cookie:** simple, but any XSS steals it. Rejected (CLAUDE.md rule).
- **Redis session store now:** survives restarts and scales, but adds a container before it is needed.
  Planned for M7.
- **Synchronizer CSRF token:** stronger than an Origin check, but needs token handling in the frontend.
  Can be added if the Origin + SameSite approach proves too weak.
- **`SameSite=Strict`:** safer, but drops the cookie when users arrive from external links (login looks lost).
- **Separate Nginx gateway container now:** no new behaviour in M2, only another container.

## Consequences
- (+) Tokens never reach browser JavaScript; CSRF is blocked by two independent layers.
- (+) No extra infrastructure in M2.
- (−) A BFF restart logs everyone out until Redis arrives (M7); one BFF instance only.
- (−) Origin checks depend on browsers sending `Origin`; very old clients may be rejected (acceptable).
- (−) Cookies are not `Secure` until HTTPS exists (M8); local development uses plain HTTP.
