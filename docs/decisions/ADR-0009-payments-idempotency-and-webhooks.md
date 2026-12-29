# ADR-0009: Demo payments, idempotency and webhooks

- **Status:** Accepted
- **Date:** 2026-12

## Context
M5 adds a payment step to checkout. The payment system is a simulation: no real money and never any card data. It
should still behave like a real gateway, because the goal is to learn the hard parts: the same request sent twice must
charge once, some outcomes arrive later through a webhook, failed payments can be retried, and a paid order can be
refunded. Order and Payment each own a database, and one transaction cannot span both. Events and a saga arrive in M7,
so M5 needs a design that is correct for the main cases and honest about the rest.

## Decision
- **No card data.** There is no card field anywhere. The customer picks a demo scenario: `SUCCESS`, `DECLINED` or
  `DELAYED` (it succeeds after `PAYMENT_DELAY_SECONDS`, default 5). The frontend says clearly that this is a demo.
- **Who calls whom.** The browser never talks to Payment about money. The BFF calls Order, and Order calls Payment with
  `X-Internal-Key`. Order sends the amount from its own stored total, so the browser cannot choose what to pay.
  Payment has a JWT guard only for a customer's read endpoints (their own payment and transaction history).
- **Payment (payment_db).** `payments` (id, order_id, customer_id, amount `DECIMAL`, currency LKR, scenario, status,
  idempotency_key, request_hash, active_order_id, created_at, updated_at) and `transactions` (id, payment_id, type
  `CHARGE` or `REFUND`, amount, outcome, created_at). Payment status: `PENDING`, `SUCCEEDED`, `FAILED`, `REFUNDED`.
- **Idempotency.** `POST /api/v1/internal/payments` requires an `Idempotency-Key` header. The key has a unique
  constraint, and the row stores a hash of order id, amount and scenario. The same key and the same request returns the
  first result. The same key with a different request returns 422. Two simultaneous requests are settled by the
  unique constraint, not by application code. A deliberate retry after a failure uses a new key and makes a new attempt.
- **One live payment per order.** `active_order_id` equals `order_id` while a payment is `PENDING` or `SUCCEEDED`, and
  is `NULL` otherwise. A unique index on it lets the database refuse a second live payment for the same order even with
  a different key (MySQL allows many `NULL`s in a unique index).
- **Refunds.** `POST /api/v1/internal/payments/{id}/refund` refunds the full amount of a `SUCCEEDED` payment. It is
  idempotent: refunding twice refunds once. Partial refunds are out of scope.
- **Delayed outcomes and the webhook.** A `DELAYED` payment stays `PENDING`. A scheduled job finishes it and calls
  `POST /api/v1/internal/payment-events` on Order with `{eventId, paymentId, orderId, type, occurredAt}`. The request
  carries `X-Webhook-Timestamp` and `X-Webhook-Signature`, the hex HMAC-SHA256 of `timestamp + "." + body` with
  `PAYMENT_WEBHOOK_SECRET` (the JDK only, no library). Order rejects a wrong signature or a timestamp older than five
  minutes with 401, and stores each `eventId` once, so a repeated event is a no-op that answers 200. Payment retries a
  failed delivery a few times with growing waits, reusing the same `eventId`.
- **One place applies results.** Immediate outcomes (the answer to the pay call) and webhook events go through the same
  idempotent method in Order, so both paths behave the same.
- **Order states.** `PENDING` (internal, before reservation) → `PENDING_PAYMENT` (stock reserved) → `PAID` | `FAILED` |
  `CANCELLED`; and `PAID` → `REFUNDED`. `CONFIRMED` is retired and old rows become `PAID` in the migration. A
  declined attempt leaves the order `PENDING_PAYMENT` so the customer can retry. After `PAYMENT_MAX_ATTEMPTS` (default
  3) failed attempts, or `PAYMENT_TIMEOUT_MINUTES` (default 15) without payment, the order becomes `FAILED` and the
  stock is released. A customer can cancel only when no attempt is `PENDING`. Cancelling a `PAID` order asks Payment for
  a refund first, and only then releases the stock and sets `REFUNDED`. If the refund call fails, the answer is 503 and
  the order stays `PAID`. Only the listed transitions are allowed, enforced in one place.
- **Reconciliation.** Order can ask Payment for a payment's status (`GET /api/v1/internal/payments/{id}`). The timeout
  job does this before failing an order. If a payment succeeds after its order is already `FAILED` or `CANCELLED`,
  Order asks for a refund.
- **Checkout uses the same idea.** Checkout takes an `Idempotency-Key` too (issue #110).
- **Config.** New variables: `PAYMENT_WEBHOOK_SECRET` (Payment and Order, required), `PAYMENT_DELAY_SECONDS`,
  `PAYMENT_MAX_ATTEMPTS`, `PAYMENT_TIMEOUT_MINUTES`. The internal key and JWT variables are reused.

## Alternatives considered
- **A card form with published test card numbers:** closer to Stripe, but it invites people to type real numbers.
  Scenarios teach the same flow without that risk.
- **Stripe test mode:** real network and an account, with less to learn about how the pieces work. May come later as an
  extra.
- **`X-Internal-Key` instead of a signature for the webhook:** simpler, but it does not teach tamper checks, timestamps
  or replay protection.
- **A lock in application code instead of unique constraints:** does not work with more than one instance of a service.
- **Server-sent events instead of polling:** nicer, more code. The payment page polls every second or two while a
  payment is pending.
- **Synchronous outcomes only:** simpler, but then the webhook and reconciliation would never be learned.
- **Events and a saga now:** the right long-term answer, but it is M7.

## Consequences
- (+) Paying the same request twice charges once, also when both arrive together.
- (+) The browser cannot choose the amount, and a webhook cannot be forged or replayed.
- (+) Both outcome paths share one idempotent method, so duplicates are harmless.
- (−) Order and Payment can still disagree after a crash (for example if a webhook never arrives). Reconciliation covers
  the timeout case, but there is no automatic repair before then. Events and a saga fix this in M7.
- (−) Webhook retries live in memory: if Payment restarts mid-retry, Order learns about the outcome only by
  reconciliation.
- (−) Polling adds a little load while payments are pending.
- (−) One shared internal key and one webhook secret, with no rotation.
