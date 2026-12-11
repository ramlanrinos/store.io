# Changelog

All notable changes to store.io are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/)
and the project uses [Semantic Versioning](https://semver.org/). One entry per tagged milestone release.

## [Unreleased]

## [0.2.0] - 2026-12-12

Milestone 2, identity and roles: users can register, log in and be recognised everywhere, and a customer and an admin
see different pages.

### Added
- **Auth service:** registration (always a `CUSTOMER`) and login with BCrypt; RS256 access tokens (15 minutes) and
  opaque, hashed, rotating refresh tokens (7 days) with reuse detection; logout; a first admin seeded from the
  environment; verification of access tokens with an `ADMIN` guard (401 and 403 as RFC 7807 problem details); OpenAPI
  and Swagger UI (`/v3/api-docs`, `/swagger-ui.html`).
- **BFF:** `/bff/auth/register`, `/bff/auth/login`, `/bff/auth/me`, `/bff/auth/logout` and `/bff/admin/ping`; an
  in-memory session in an HttpOnly, SameSite=Lax cookie with idle (30 min) and absolute (8 h) timeouts; automatic
  access-token refresh; a CSRF guard (matching `Origin` and a JSON body); rate limiting on login and register.
- **Frontend:** `react-router`, login and register pages, a placeholder home page per role, and route guards (a
  convenience: the BFF and the services enforce roles).
- **Tests and CI:** 122 Auth tests (including an attack-surface suite), 36 BFF tests, 22 frontend tests, and
  `scripts/smoke-test.sh`, which CI runs against the whole stack (register, login, 403 for a customer on the admin API,
  200 for the seeded admin, logout, CSRF guard).
- **Decisions:** ADR-0005 (token design and signing keys) and ADR-0006 (BFF session, CSRF and Nginx as reverse proxy).
- New environment variables: `JWT_PRIVATE_KEY`, `JWT_PUBLIC_KEY` (required), `INITIAL_ADMIN_EMAIL`,
  `INITIAL_ADMIN_PASSWORD` (optional) and the BFF's `PUBLIC_ORIGIN`, `COOKIE_SECURE`, `SESSION_IDLE_MINUTES`,
  `SESSION_ABSOLUTE_HOURS`, `RATE_LIMIT_MAX`. See `.env.example` and the service READMEs.

### Changed
- Access tokens must now carry an expiry. A test found that a validly signed token without `exp` was accepted.
- The session route is `GET /bff/auth/me` (the roadmap had said `GET /bff/me`).

### Known limitations
- Sessions live in BFF memory, so a BFF restart logs everyone out (Redis in M7).
- An access token stays valid for its 15 minutes after a user is demoted or deleted.
- The session cookie has no `Secure` flag until HTTPS (M8).
- Only the Auth service verifies tokens so far; the other four services get the same guard when they get real APIs.
- No password reset, email verification or social login.

## [0.1.0] - 2026-12-06

Milestone 1, the walking skeleton: the whole architecture runs end to end with no business features yet.

### Added
- Five Spring Boot 4.2 services (auth, catalog, cart, order, payment) on Java 25, each with `GET /health`, a Flyway
  baseline migration, two tests (web layer, and Flyway against MySQL with Testcontainers) and a multi-stage Dockerfile.
- MySQL 8.4 with one database and one user per service; each user can only use its own database.
- Node.js 24 BFF (Express 5, TypeScript) with `GET /bff/status`, which pings every service and reports UP or DOWN.
- React 19 page "System status" (Vite, Tailwind 4) that shows the BFF's answer, served by Nginx.
- `docker compose up --build` starts everything; only the frontend is published.
- GitHub Actions CI on every pull request: Maven build and tests per service, typecheck, tests and build for the BFF and
  frontend, and a Compose smoke test.

### Changed
- Documentation: Spring Boot version moved from 4.0 to 4.2 (ADR-0004 amendment); ADR-0001 to 0003 accepted;
  commits made with Claude's help carry a `Co-Authored-By` trailer.

### Known limitations
- The Java services have no Docker healthchecks (their image has no curl or wget); the BFF reports their state.
- No branch protection on `main` yet.
- No authentication, caching or messaging (planned for later milestones).

### Added
- Project documentation: vision, requirements, architecture, roadmap, learning plan, first architecture decisions.
