# payment-service

The simulated payment gateway (M5). **No real card data is ever collected, sent or stored.**

- **Stack:** Java 25 (JDK), Spring Boot 4.2, Maven Wrapper (see ADR-0004)
- **Owns:** `payment_db`
- **Status:** M5 in progress. The payment API with demo scenarios and idempotency (issue #103) is done. Delayed outcomes and the webhook (#104), refunds and the history API (#105) come next.

Design: [ADR-0009](../../docs/decisions/ADR-0009-payments-idempotency-and-webhooks.md). The outcome of a payment depends on a **demo scenario**, not on a card: `SUCCESS` succeeds at once, `DECLINED` fails at once, `DELAYED` stays `PENDING` (it finishes later, in #104). Order calls Payment with the amount from its own stored total, so a browser can never choose what to pay.

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/health` | `{"service":"payment-service","status":"UP"}` |
| GET | `/v3/api-docs`, `/swagger-ui.html` | the API description (public, read-only) |

### Internal API (for the Order service; needs the `X-Internal-Key` header)
Nginx and the BFF never forward these paths. A missing or wrong key is `401`, and a bearer token is not looked at here.

| Method | Path | Does | Success |
|---|---|---|---|
| POST | `/api/v1/internal/payments` | create a payment: header `Idempotency-Key` (1 to 64 characters: letters, digits, `. _ : -`) and body `{"orderId": 5, "customerId": "<uuid>", "amount": "250.00", "scenario": "SUCCESS"}` | `201` new payment, `200` the same request again (the first payment is returned) |
| GET | `/api/v1/internal/payments/{id}` | read a payment (Order uses it to check a status) | 200, or 404 |
| POST | `/api/v1/internal/payments/{id}/refund` | refund the full amount of a successful payment (no body, no `Idempotency-Key`) | `200` the refunded payment, also when it was refunded before (nothing new is written); `404`; `409` if the payment is `PENDING` or `FAILED` |

Rules for the create call:
- The same key with the same request returns the first payment and charges once, also when requests arrive at the same moment.
- The same key with a different request is `422`.
- An order that already has a pending or successful payment (under any key) is `409`. A failed payment does not block a new try: the customer retries with a new key.
- `amount` is LKR with at most 2 decimals and above 0; `scenario` is `SUCCESS`, `DECLINED` or `DELAYED`; a bad value is `400`.

### Refunds
- Only a `SUCCEEDED` payment can be refunded, and always in full (partial refunds are out of scope). The payment becomes `REFUNDED` and a `REFUND` transaction with the full amount is written, in one database transaction.
- Refunding again is safe: the answer is `200` with the same payment and nothing new is written. This also holds when two refunds arrive at the same moment: one `UPDATE ... WHERE status = 'SUCCEEDED'` decides the winner, and a unique constraint on `transactions (payment_id, type)` is the safety net.
- A refunded payment is no longer "live", so its order's `active_order_id` is cleared.

### Delayed payments and the webhook
A `DELAYED` payment is created `PENDING`. A background job (every second) moves it to `SUCCEEDED` once it is older than `PAYMENT_DELAY_SECONDS`, in one transaction together with its `CHARGE` record. Only one job run can win that update, so a payment completes once.

Then Payment tells Order: `POST {ORDER_SERVICE_URL}/api/v1/internal/payment-events` with `{"eventId": "pay-12-PAYMENT_SUCCEEDED", "paymentId": 12, "orderId": 5, "type": "PAYMENT_SUCCEEDED", "occurredAt": "..."}`.
- Headers `X-Webhook-Timestamp` (epoch seconds) and `X-Webhook-Signature`: the hex HMAC-SHA256 of `timestamp + "." + body` with `PAYMENT_WEBHOOK_SECRET`.
- The `eventId` is built from the payment id, so it never changes between retries. Order stores it once and ignores repeats.
- Any answer other than 2xx, or no answer, is retried after 1, 2 and 4 seconds (4 attempts in total, each with a 2 s connect and 5 s read timeout). Retries are kept in memory: if Payment restarts mid-retry, Order catches up by asking `GET /api/v1/internal/payments/{id}`.
- `SUCCESS` and `DECLINED` payments finish at once and send no webhook: Order sees the result in the answer to its create call.

### Customer API (needs the `CUSTOMER` role)
The customer is the user id in the access token (`sub`). A visitor gets `401`, an admin `403`.

| Method | Path | Does | Success |
|---|---|---|---|
| GET | `/api/v1/payments/{id}` | read one of my payments | 200, or 404 (also for someone else's payment) |
| GET | `/api/v1/payments/{id}/transactions` | the history of one of my payments: `[{id, type, amount, outcome, createdAt}]`, oldest first (`CHARGE`, then `REFUND` if refunded) | 200, or 404 (also for someone else's payment) |

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DB_URL` | JDBC URL, e.g. `jdbc:mysql://localhost:3306/payment_db` | none (required) |
| `DB_USER` | database user | none (required) |
| `DB_PASSWORD` | database password | none (required) |
| `JWT_PUBLIC_KEY` | Auth's public key (base64 of the PEM text, one line); Payment only verifies tokens | none (required) |
| `JWT_ISSUER` | expected token issuer | `store.io-auth` |
| `INTERNAL_API_KEY` | shared secret for Order's calls (at least 16 characters) | none (required) |
| `PAYMENT_WEBHOOK_SECRET` | secret that signs the webhooks sent to Order (at least 16 characters; Order must share it) | none (required) |
| `ORDER_SERVICE_URL` | base URL of the Order service, e.g. `http://order-service:8080` | none (required) |
| `PAYMENT_DELAY_SECONDS` | seconds before a `DELAYED` payment succeeds | `5` |
| `SERVER_PORT` | HTTP port | `8080` |

## Build and test
Needs a JDK 25 (not only a JRE) and a running Docker daemon (the tests start MySQL 8.4 with Testcontainers).
```bash
./mvnw verify
```
The first run is slow (it downloads dependencies and the `mysql:8.4` image).
If Testcontainers cannot find Docker Desktop, set `DOCKER_HOST=unix:///home/<you>/.docker/desktop/docker.sock`.

## Docker image
```bash
docker build -t store-io/payment-service:dev .
```
The image runs as a non-root user. It needs the `DB_*`, `JWT_PUBLIC_KEY` and `INTERNAL_API_KEY` variables at start-up; docker-compose provides them.
