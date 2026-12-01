# ADR-0004: Runtime and build versions

- **Status:** Accepted
- **Date:** 2026-12
- **Related:** GitHub issue #1, ADR-0001 (microservices from the start)

## Context
Five Spring Boot services, one Node.js BFF and one React app must use consistent, supported versions from the first
commit. "Supported" means they still receive security fixes for the lifetime of the project.

Note: exact patch versions are verified against the official release pages (start.spring.io, nodejs.org, Docker Hub
tags) when each component is first created in M1, then pinned.

## Decision

| Area | Choice | Why | Fallback |
|---|---|---|---|
| Java | **25 (LTS)**, Eclipse Temurin | Current LTS, supported for years; records, virtual threads and pattern matching are good to learn on | 21 (LTS) if a tool or library lags |
| Spring Boot | **4.2.x, latest patch** (see Amendment) (Spring Framework 7) | Boot 3.x is at or near the end of open-source support; starting on 3.x would force a mid-project migration | 3.5.x |
| Build (Java) | **Maven + Maven Wrapper (`mvnw`)** | Matches the project plan; the wrapper pins the Maven version so no local install is needed | Gradle |
| Node.js | **Latest LTS (24 or newer)** | Runs the BFF and the frontend tooling; pinned in `.nvmrc` | previous LTS |
| Node language | **TypeScript 5.x**, strict mode | Project plan | none |
| BFF framework | **Express 5** | Current major with async error handling built in | none |
| Frontend | **React 19**, Vite (current major), Tailwind CSS 4 | Project plan | none |
| Package manager | **npm** (lockfile committed) | Fewest moving parts to learn | pnpm |
| Database | **MySQL 8.4 LTS** (`mysql:8.4`) | Current LTS series; 8.0 is end-of-life | newer LTS if released |
| Migrations | **Flyway** (version managed by Spring Boot) | Project plan | none |
| Testing | JUnit 5 + Mockito, **Testcontainers** (MySQL), Vitest | Real database in integration tests | none |
| Containers | Docker Engine + Compose v2 | Project plan | none |

### Pinning rules
- Dockerfiles and `docker-compose.yml` use **explicit tags** (for example `mysql:8.4`, `eclipse-temurin:25-jre`,
  `node:24-alpine`), never `latest`.
- Java release is set once (`maven.compiler.release`); Node is pinned by `.nvmrc` and `engines` in `package.json`.
- **All five services use the same Spring Boot version.** They remain independent Maven projects (no shared parent
  POM at first), so a service can be upgraded on its own later.
- Dependency updates arrive as pull requests (Dependabot) once CI exists. No silent upgrades.

## Alternatives considered
- **Spring Boot 3.5 + Java 21:** more tutorials and answers available, but a forced migration soon after. Kept as the fallback for all five services together.
- **Gradle:** flexible, but Maven matches the plan and has the simpler mental model for a first multi-service build.
- **Shared parent POM:** removes duplication, but couples the services' builds. Revisit if duplication becomes painful.

## Consequences
- (+) Everything in use is current and supported through the whole project.
- (−) Spring Boot 4 and Java 25 are new: many tutorials still target Boot 3, and some APIs changed (modular starters, Jackson 3, Spring Security 7). Expect to rely on the official documentation.
- (−) If a needed library is not ready for Boot 4, the fallback (Boot 3.5 + Java 21) is decided once, for all five services together.
- (−) Independent POMs mean a small amount of duplicated build configuration.

## Amendment, 2026-12-01: Spring Boot 4.2.x
When this ADR was written, Boot 4.0.x was assumed to be the newest line. Checking start.spring.io on 2026-12-01 showed
**4.2.0 as the current default** (4.1.3 and 4.0.10 also available), with Java 25 supported.

- **Decision:** all five services use **Spring Boot 4.2.x** (latest patch) instead of 4.0.x. Nothing else in the table changes.
- **Why:** the project is only starting, so there is no migration cost, and the newest line has the longest support window.
- **Unchanged:** the fallback (Boot 3.5 + Java 21, all five services together) and every pinning rule above.
