# auth-service

Registration, login, JWTs and roles (real features arrive in M2).

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `auth_db`
- **Status:** registration (#32), login with a signed access token (#33), and refresh and logout (#34) work. The admin seed and role enforcement follow in the next M2 tasks. This service is also the template for the other four.

## Endpoint
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"auth-service","status":"UP"}` |
| POST | `/api/v1/auth/register` | `201 {"id","email","role":"CUSTOMER"}` |
| POST | `/api/v1/auth/login` | `200 {"accessToken","tokenType":"Bearer","expiresIn":900,"refreshToken"}` |
| POST | `/api/v1/auth/refresh` | `200` same body as login, `401` if the token is invalid |
| POST | `/api/v1/auth/logout` | `204` (always, even for an unknown token) |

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

### Login
```bash
curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"alice@example.com","password":"secret123"}'
```
- The access token is a JWT signed with **RS256**, valid **15 minutes** (ADR-0005). Claims: `iss` = `store.io-auth`,
  `sub` = user id, `role`, `iat`, `exp`, `jti`. It holds no email and no personal data.
- Wrong email and wrong password give the **same** `401` message. For an unknown email the service still runs a
  BCrypt check, so the response time does not reveal whether an email is registered.
- `iss` is not a URL: read it with `getClaimAsString("iss")`, because `Jwt.getIssuer()` expects a URL.

### Refresh and logout
```bash
curl -s -X POST http://localhost:8080/api/v1/auth/refresh \
  -H 'Content-Type: application/json' -d '{"refreshToken":"<token from login>"}'
curl -i -X POST http://localhost:8080/api/v1/auth/logout \
  -H 'Content-Type: application/json' -d '{"refreshToken":"<token>"}'
```
- The refresh token is a random **opaque** string (32 random bytes, base64url), valid **7 days**. It is not a JWT.
  The database stores only its **SHA-256 hash**, so a database leak does not leak usable tokens.
- **Rotation:** each refresh revokes the old token and returns a new access token and a new refresh token.
- **Reuse detection:** presenting an already used token means it may have been stolen, so **all** refresh tokens of
  that user are revoked and the call returns `401`. Other users are not affected.
- Unknown, expired and revoked tokens all give the same `401`. Logout revokes one token only (other devices stay
  logged in) and can be repeated safely.
- Expired rows are not deleted yet (a cleanup job is a backlog item).

## JWT keys
The service refuses to start without two keys. Each is the **base64 of a PEM key on one line**: the private key
(PKCS#8) signs tokens, the public key (X.509) verifies them. The keys must be RSA, at least 2048 bits.
Generate your own pair and append it to your local `.env` (nothing is written to disk besides `.env`):
```bash
KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048)
echo "JWT_PRIVATE_KEY=$(echo "$KEY" | base64 -w0)" >> .env
echo "JWT_PUBLIC_KEY=$(echo "$KEY" | openssl pkey -pubout | base64 -w0)" >> .env
```
If `.env` already has `JWT_*=change-me` lines from `.env.example`, delete those two lines first.
**Never commit or paste the private key.** Tests generate a throwaway pair in memory, and CI generates one per run.

## Database
`V2__users.sql` creates `users` (UUID id, unique lower-case email, BCrypt `password_hash`, `role` column limited to
`CUSTOMER` or `ADMIN`, `created_at`). One user has one role, so a column is used instead of a roles table.
`V3__refresh_tokens.sql` creates `refresh_tokens` (UUID id, `user_id` foreign key with `ON DELETE CASCADE`, unique
`token_hash` CHAR(64), `expires_at`, `created_at`, nullable `revoked_at`).

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/auth_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PRIVATE_KEY` | base64 of the PKCS#8 PEM private key (signs tokens) | none (required) |
| `JWT_PUBLIC_KEY` | base64 of the X.509 PEM public key (verifies tokens) | none (required) |
| `jwt.refresh-token-ttl` (application.yml) | refresh token lifetime | `P7D` (7 days) |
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
