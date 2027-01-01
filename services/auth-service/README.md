# auth-service

Registration, login, JWTs and roles (real features arrive in M2).

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `auth_db`
- **Status:** registration (#32), login with a signed access token (#33), refresh and logout (#34), the seeded first admin (#35), token verification with an ADMIN guard (#36) and the OpenAPI/Swagger documentation (#39) work. This service is also the template for the other four.

## Endpoint
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"auth-service","status":"UP"}` |
| POST | `/api/v1/auth/register` | `201 {"id","email","role":"CUSTOMER"}` |
| POST | `/api/v1/auth/login` | `200 {"accessToken","tokenType":"Bearer","expiresIn":900,"refreshToken"}`, `401` wrong email or password, `403` correct password but the account is locked |
| POST | `/api/v1/auth/refresh` | `200` same body as login, `401` if the token is invalid |
| POST | `/api/v1/auth/logout` | `204` (always, even for an unknown token) |
| GET | `/api/v1/auth/me` | `200 {"id","role"}`, any signed-in user (`Authorization: Bearer <access token>`) |
| GET | `/api/v1/admin/ping` | `200 {"status":"ok"}`, **ADMIN only** (a guard check) |
| GET | `/api/v1/admin/users` | **ADMIN only.** `200` a page of `{"id","email","role","status","createdAt"}`, newest first. Query: `role`, `status`, `page` (from 0), `size` (default 20, max 100) |
| GET | `/api/v1/admin/users/summary` | **ADMIN only.** `200` customer counts for the dashboard: `total`, `active`, `locked`, `registeredLast7Days` and `generatedAt`. Admins are not counted; an empty table gives zeros. One aggregate query, answered from the covering index `ix_users_role_status_created` (V6) |
| POST | `/api/v1/admin/users/{id}/lock` | **ADMIN only.** `200` the user with `status` `LOCKED`. `404` unknown id, `409` own account or another admin |
| POST | `/api/v1/admin/users/{id}/unlock` | **ADMIN only.** `200` the user with `status` `ACTIVE`. `404` unknown id |
| GET | `/api/v1/admin/audit` | **ADMIN only.** `200` a page of audit entries `{"id","actorId","action","targetType","targetId","details","createdAt"}`, newest first. Query: `action`, `actor`, `page`, `size` (max 100). Read only: there is no endpoint that writes, changes or deletes entries |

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

### Locked accounts (M6, ADR-0010)
- Every user has a `status`: `ACTIVE` or `LOCKED`. Existing users became `ACTIVE` with migration V4.
- A locked user cannot log in and cannot refresh. Locking also revokes all of their refresh tokens, in the same
  transaction as the status change. Locking or unlocking twice changes nothing.
- Login checks the password **first**. Only a correct password on a locked account gives `403 "Account locked"`, so
  nobody can find out which emails are locked without knowing the password. A wrong password still gives the usual `401`.
- An admin cannot lock themselves or another admin (`409`), so the shop cannot lock out its last admin. The admin's id
  is read from the verified token, never from the request.
- **Known limit:** an access token issued before the lock keeps working until it expires (15 minutes at most).
  Checking a blocklist on every call is not worth it for this project. A test pins this behaviour.
- Lock and unlock are written to the audit log (see below).

### Audit log (M6, ADR-0010)
- Table `audit_log` (V5): actor id, action (`USER_LOCKED`, `USER_UNLOCKED`), target type and id, details (the target's
  email at that time), time. `id` is an auto-increment number, so entries have a real order inside this service.
  There is no foreign key to `users`, so the log outlives a user.
- **Same transaction:** `AuditLog.record` is `@Transactional(propagation = MANDATORY)`. It joins the transaction of
  the lock or unlock, so the change and its entry are saved together or not at all. Called without a transaction it
  fails instead of writing on its own.
- **Only real changes are logged.** Repeating a lock or unlock that changes nothing, a refused action (409, 404, 403)
  and the seeded first admin write no entry.
- **The actor comes from the verified token**, never from the request.
- **Append-only in the code:** the entity is Hibernate `@Immutable`, the repository is not a `JpaRepository` and has
  only `save` and a read query, and the API has no write endpoint. Tests check all three.
- **Known limit:** someone with direct access to the database can still edit rows. Triggers that block `UPDATE` and
  `DELETE` would stop that too, but they need extra MySQL privileges when binary logging is on. It is on the list for
  the security review.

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

## API documentation
The service describes itself with OpenAPI (springdoc-openapi 3.0.3):
- `GET /v3/api-docs`: the OpenAPI JSON.
- `GET /swagger-ui.html`: Swagger UI. Log in with `POST /api/v1/auth/login`, press **Authorize** and paste the
  `accessToken` to try `/me` and the admin endpoint.

Both are public: they describe the API and expose no data, and every endpoint still enforces its own rules. The service is
not reachable from the internet (only Nginx is, and it does not forward these paths). To switch them off, set
`springdoc.swagger-ui.enabled=false` and `springdoc.api-docs.enabled=false`. A test fails if a controller endpoint is
missing from the documentation.

## Access control
Every request needs a valid access token (`Authorization: Bearer ...`) **except** `/health` and
`POST /api/v1/auth/register|login|refresh|logout`. Anything not listed is closed by default.
`/api/v1/admin/**` additionally needs the `ADMIN` role.
- The token is verified with the **public key** (RS256 only, expiry, issuer `store.io-auth`). The `role` claim becomes
  the authority `ROLE_CUSTOMER` or `ROLE_ADMIN`. A token without a `role` gets no rights.
- **401** (RFC 7807, `WWW-Authenticate: Bearer`): no token, malformed, expired, wrong signature, wrong issuer, unsigned
  (`alg: none`), or a refresh token used as an access token. **403**: a valid token with the wrong role, for example a
  customer calling `/api/v1/admin/**`. The messages are fixed and never say why a token was rejected.
- The service is stateless (no session, no cookie), so CSRF protection is off here. The BFF owns the cookie and does
  the Origin check (ADR-0006).
- Other services will copy this setup (public key only) when they get real APIs.

## Security tests
`SecurityIntegrationTest` covers the basic rules (401 without a usable token, 403 for the wrong role, public paths).
`AttackSurfaceIntegrationTest` covers what an attacker would try on top of that:

| Group | Protects against |
|---|---|
| Token attacks | algorithm confusion (HS256 with the public key as secret), tokens not valid yet, tokens with no expiry |
| Role claim abuse | `admin`, `SUPERUSER`, `ADMIN ` with a space, a list or an object in place of `ADMIN` |
| Path and method tricks | trailing slash, `//`, `;jsessionid`, `%2f`, `..`, other case, `PUT`/`PATCH`/`DELETE` on public paths |
| CORS and headers | cross-origin calls (the service is not browser-facing), cached token responses, leaked stack traces |
| Injection and logs | SQL metacharacters in the email, passwords written to the log |

Known limit: an access token stays valid for its 15 minutes even if the user is demoted or deleted meanwhile. That is the
trade-off of short-lived JWTs; the refresh token is checked against the database, so the user cannot extend it.

## First admin
Registration only creates `CUSTOMER`s, so the first `ADMIN` is created at start-up from two optional settings
(`INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD`, see `.env.example`).
- Set both or neither. Only one set, an invalid email or a password that breaks the registration rules **stops the
  service from starting** (the message never contains the password).
- If no user has that email, an `ADMIN` is created. If a user with that email already exists, **nothing changes**:
  no password reset and no promotion. So restarts are safe, and changing the variable later does not reset the admin.
- Without the seed, the emergency route is a manual database edit. Promoting users from the admin page comes in M6.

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
`V4__user_status.sql` adds `users.status` (`ACTIVE` or `LOCKED`, default `ACTIVE`, CHECK constraint) and an index on
`created_at` for the newest-first admin list.
`V5__audit_log.sql` creates `audit_log` (auto-increment `id`, `actor_id`, `action`, `target_type`, `target_id`,
`details`, `created_at`) with indexes on time, action and actor.
`V6__summary_index.sql` adds the covering index (`role`, `status`, `created_at`) that answers the admin customer summary from the index alone.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/auth_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PRIVATE_KEY` | base64 of the PKCS#8 PEM private key (signs tokens) | none (required) |
| `JWT_PUBLIC_KEY` | base64 of the X.509 PEM public key (verifies tokens) | none (required) |
| `jwt.refresh-token-ttl` (application.yml) | refresh token lifetime | `P7D` (7 days) |
| `INITIAL_ADMIN_EMAIL` | email of the first admin (optional, set with the password) | empty (no seed) |
| `INITIAL_ADMIN_PASSWORD` | password of the first admin (optional) | empty (no seed) |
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
