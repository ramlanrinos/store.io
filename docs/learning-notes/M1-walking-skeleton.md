# M1 — Walking skeleton: learning note

Status: **draft written with Claude's help. The self-check answers below are suggestions: rewrite them in your own
words before you consider M1 learned.**

## What was built
A system with no features that still runs end to end:

```
Browser → frontend (Nginx, :8080) → /bff → Node BFF → auth | catalog | cart | order | payment → mysql
```

- Five Spring Boot services, each owning one database (`auth_db`, `catalog_db`, ...) and one MySQL user that can only
  use that database.
- A BFF that calls `GET /health` on each service in parallel and answers `/bff/status`.
- A React page that shows the result, and Compose and CI that build and run all of it from a fresh clone.

## What was hard, and what it taught
| Problem | Root cause | Lesson |
|---|---|---|
| `release version 25 not supported` | Only a JRE 25 (and a JDK 21) was installed. Compiling needs a JDK of the same version. | A JRE runs programs, a JDK builds them. |
| Flyway test did not run | Surefire only runs classes named `*Test`; `*IT` belongs to the failsafe plugin. | Build tools find tests by naming convention. |
| Testcontainers could not find Docker | Docker Desktop's socket is not the system default (`DOCKER_HOST`). | Tools find the Docker daemon through a socket path. |
| `dependency:go-offline` failed in the image build | The container's network was slow, and the goal fetched more than needed. A cache mount with a plain `package` is simpler. | Prefer the simplest build step, and cache downloads with BuildKit. |
| Database init script did not re-run | The official MySQL image runs `/docker-entrypoint-initdb.d` only when the data volume is empty. | Containers are replaceable, volumes keep state. Reset with `down -v` (this deletes data). |
| Port 3306 already in use | A MySQL installed on the host. | Make host ports configurable (`MYSQL_HOST_PORT`). |
| `payment-service` failed in CI after 10 s | The Maven wrapper could not download Maven (a network error). A re-run passed. | Read the log before changing code: not every red check is a code bug. |
| Frontend could not reach the BFF | In dev the browser and BFF are on different ports. | Call a relative path, and let the Vite proxy (dev) or Nginx (Compose) forward it. No CORS needed. |

## Self-check (rewrite in your own words)
1. **What does each container in `docker compose up` do, and how do they find each other?**
   Suggested: `mysql` stores data (five databases); five services hold the business logic of their area; `bff` is the
   only thing the browser reaches, and aggregates; `frontend` is Nginx serving the React app and forwarding `/bff`.
   Compose gives every service a DNS name equal to its service name (`mysql`, `auth-service`, `bff`) on a private
   network, so they connect by name, for example `jdbc:mysql://mysql:3306/auth_db`.
2. **Why does each service have its own database?**
   Suggested: so a service owns its data and can change it freely; others can only use its API. The per-service MySQL
   user enforces this: logging in as `auth_user` and running `USE catalog_db` gives "Access denied".
3. **What happens in CI when a test fails on a pull request?**
   Suggested: the job for that part turns red, the other jobs still finish (`fail-fast: false`), the compose smoke test
   is skipped because it needs the others, and the PR shows "Some checks were not successful". Merging is blocked only
   once branch protection requires the checks.

## Open questions and ideas
- A shared parent POM for the five services, to remove the duplicated Maven configuration?
- Healthchecks for the Java services (Spring Boot Actuator, or a curl in the image)?
- Branch protection on `main`: require the CI checks to pass.
- Dependabot to keep dependencies and action versions current (backlog).
