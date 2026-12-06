# Changelog

All notable changes to store.io are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/)
and the project uses [Semantic Versioning](https://semver.org/). One entry per tagged milestone release.

## [Unreleased]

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
