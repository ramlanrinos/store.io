# bff

The Node.js backend-for-frontend (see ADR-0002). It is the only backend the browser talks to.

- **Stack:** Node.js 24 (LTS), TypeScript 5 (strict), Express 5, npm, Vitest (see ADR-0004)
- **Owns:** the browser session (HttpOnly cookie, from M2), aggregation of data from several services, response shaping
- **Does not own:** business logic and data storage. Those belong to the Spring Boot services.
- **Status:** skeleton (issue #9). It starts and reports the health of the five services. No sessions or login yet.

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"bff","status":"UP"}` |
| GET | `/bff/status` | `{"services":{"auth":"UP","catalog":"UP","cart":"UP","order":"UP","payment":"DOWN"}}` |

`/bff/status` calls `GET /health` on each service in parallel. A service that is unreachable, slow (timeout), or does
not answer `{"status":"UP"}` is reported as `DOWN`. One bad service never breaks the others. Unknown paths and
unexpected errors return RFC 7807 problem details.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `AUTH_URL`, `CATALOG_URL`, `CART_URL`, `ORDER_URL`, `PAYMENT_URL` | base URL of each service, e.g. `http://localhost:8081` | none (required, the BFF refuses to start without them) |
| `PORT` | HTTP port | `3000` |
| `PING_TIMEOUT_MS` | timeout per service ping | `2000` |

## Run and test
Needs Node 24 (`.nvmrc`; with nvm run `nvm use`).
```bash
npm install
npm test            # Vitest, no running services needed (fetch is mocked)
npm run typecheck
npm run dev         # needs the five *_URL variables set
```

## Docker image
```bash
docker build -t store-io/bff:dev .
```
The image runs as the non-root `node` user. docker-compose (issue #11) will provide the `*_URL` variables.
