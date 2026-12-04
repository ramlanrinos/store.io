# payment-service

The simulated payment gateway: payments, refunds and transaction records (real features arrive in M5).
No real card data is ever collected.

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `payment_db`
- **Status:** skeleton (issue #7). It starts, serves `GET /health`, and applies a baseline Flyway migration. It was copied from the auth-service skeleton.

## Endpoint
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"payment-service","status":"UP"}` |

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/payment_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the Flyway test starts MySQL 8.4 with Testcontainers).
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/payment-service:dev .
```
The image runs as a non-root user. It needs the `DB_*` variables at start-up; docker-compose (issue #11) will provide them.
