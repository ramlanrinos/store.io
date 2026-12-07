# auth-service

Registration, login, JWTs and roles (real features arrive in M2).

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `auth_db`
- **Status:** registration works (issue #32). Login, tokens and roles enforcement follow in the next M2 tasks. This service is also the template for the other four.

## Endpoint
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"auth-service","status":"UP"}` |
| POST | `/api/v1/auth/register` | `201 {"id","email","role":"CUSTOMER"}` |

### Register
```bash
curl -i -X POST http://localhost:8080/api/v1/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"email":"alice@example.com","password":"secret123"}'
```
- The role is **always `CUSTOMER`**. A `role` sent by the client is ignored. The first admin comes from a seed (later task).
- Email: valid format, up to 255 characters, stored lower-case (`A@x.com` and `a@x.com` are the same account).
- Password: 8 to 72 printable ASCII characters with at least one letter and one digit. BCrypt reads only the first
  72 bytes, so longer passwords are rejected instead of silently cut.
- Errors use RFC 7807 (`application/problem+json`): `400` with an `errors` list of `{field, message}`, and `409` if the
  email is already registered. The response never contains the password or its hash.
- A duplicate email reveals that the address is registered. This is accepted for now; the BFF rate limit reduces abuse.

## Database
`V2__users.sql` creates `users` (UUID id, unique lower-case email, BCrypt `password_hash`, `role` column limited to
`CUSTOMER` or `ADMIN`, `created_at`). One user has one role, so a column is used instead of a roles table.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/auth_db` | none (required) |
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
docker build -t store-io/auth-service:dev .
```
The image runs as a non-root user. It needs the `DB_*` variables at start-up; docker-compose (issue #11) will provide them.
