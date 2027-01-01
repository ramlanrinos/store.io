# M5 — Demo payments: learning note

Status: **draft written with Claude's help. The self-check answers below are suggestions: rewrite them in your own
words before you consider M5 learned.** (The M2, M3 and M4 notes still wait for the same.)

## What was built
Checkout now ends in a payment step. The payment is a simulation (no card data, ever), but it behaves like a real gateway:
it can succeed, be declined, or answer late, and a paid order can be refunded.

```
Browser ─▶ Nginx ─▶ BFF ──customer's token──▶ Order service ──X-Internal-Key──▶ Payment service ──▶ payment_db
 (pay page,          (only the scenario        │  pay: key = "order-<id>-attempt-<n>"     │ SUCCESS  → SUCCEEDED now
  polling,            travels on)              │  amount = Order's own stored total       │ DECLINED → FAILED now
  refund button)                               │                                          │ DELAYED  → PENDING, finished later
                                               ◀── signed webhook (HMAC) ─────────────────┘
                                               │  applied once per event id
                                               └─ order: PENDING_PAYMENT → PAID | FAILED | CANCELLED,  PAID → REFUNDED
 a timer in Order fails orders that stay unpaid too long and gives the stock back
```

- **Payment service:** a payment belongs to one order. The `Idempotency-Key` header makes a call safe to repeat: the same key
  and request returns the first payment, the same key with a different request is `422`. A unique database column also
  allows only one *live* payment (pending or succeeded) per order, even under another key (`409`). Refunds are full and
  idempotent. Every step is stored as a transaction record.
- **Webhook:** for a delayed payment, Payment calls Order later. The call carries a timestamp and an HMAC-SHA256 signature of
  `timestamp + "." + body`, made with a secret only the two services know. Order refuses a wrong signature or an old
  timestamp (`401`) and remembers every event id, so a repeated event changes nothing.
- **One place applies results:** the answer to the pay call and the webhook go through the same idempotent method in Order,
  so both paths behave the same way.
- **Order:** states `PENDING_PAYMENT`, `PAID`, `FAILED`, `REFUNDED`. The amount is never taken from the browser. After 3
  declined attempts the order fails and the stock goes back. A timer (`PaymentTimeoutJob`) fails orders that stay unpaid for
  15 minutes. Cancelling a `PAID` order refunds it first, then returns the stock.
- **Idempotent checkout:** `POST /orders` needs an `Idempotency-Key`. Order stores the key and a hash of the address. Same key
  and address returns the first order; another address is `422`; a checkout still running or failed is `409`. Two requests at
  the same moment race on a unique constraint, and the loser becomes a replay.
- **BFF and frontend:** the BFF passes the scenario and the checkout key on and nothing else. The frontend has the payment
  page, polling while a payment is pending, payment history and refund, and one random key per checkout attempt.
- **Tests:** Order 137, Payment 81, BFF 89, frontend 172, plus smoke steps and two more Playwright tests for payments.

## What was hard, and what it taught
| Problem | Root cause | Lesson |
|---|---|---|
| A test that sends 10 payments at once failed only on CI | On a slow runner, late requests see the order already `PAID` and correctly get `409`, but the test expected `200` for all. | A concurrency test must accept every *correct* outcome, and still prove the important one (exactly one charge). |
| My first fix, `containsOnly(200, 409)`, failed | AssertJ's `containsOnly` needs both values to appear. | Read what an assertion really means. I used "all are 200 or 409" plus "at least one is 200". |
| A new test failed by counting 2 stock reservations instead of 1 | The fake Catalog is shared by the whole test class, so a late request from an earlier test was counted. | Count only what your own test created (this customer's orders), not global counters. |
| A timeout test expected no Catalog calls but saw some | The test's own checkout setup had already called Catalog. | Reset counters right before the action you want to observe. |
| A request could say "cart is empty" although the order was made | It looked up the key, then read the cart after the first request had emptied it. | Think through the time between two steps. The fix: when the cart is empty, look the key up once more. |
| A mutation check survived at first (skipping the early key lookup) | The replay test did not check that Cart and Catalog were left alone. | A test that passes with broken code proves little. Add the assertion that the mutation violates. |
| Frontend tests ran before the page loaded | The helper clicked a radio button before it existed. | In UI tests, wait for the element (`findBy...`), never assume it is there. |
| CI had no `gh` login on my side | I could not read the checks myself. | Know what you can observe. Read job logs from the page, and ask when you cannot. |

## Self-check (rewrite in your own words)
1. **Why does a payment need an idempotency key?**
   Suggested: networks fail and users click twice. Without a key, a retry creates a second charge. With a key the server
   stores the first result and returns it again, so repeating is safe.
2. **Why is a hash of the request stored with the key?**
   Suggested: the same key with a *different* request is a bug or an attack, not a retry. The hash lets the server tell the
   two apart and answer `422`.
3. **What stops two payments for one order even with different keys?**
   Suggested: a unique index on a column that equals the order id only while the payment is live. The database refuses the
   second one, so no application check can be raced.
4. **Why is the webhook signed, and why is the timestamp part of it?**
   Suggested: anyone could call the webhook and say "paid". The signature proves the sender knows the secret. The timestamp
   limits replaying an old, valid request.
5. **Why does Order remember event ids?**
   Suggested: Payment retries failed deliveries, so the same event can arrive twice. Storing the id makes the second one a
   no-op instead of a double update.
6. **Why does the amount come from Order and not from the browser?**
   Suggested: anything from the browser can be changed. Order already stored the total it computed, so that is the only
   number that may be charged.
7. **Why a timeout job, and why compare against the Java clock and not the database clock?**
   Suggested: an order that is never paid would hold stock forever. The job fails it and releases the stock. Using one
   clock in the application keeps the cutoff the same for every query and makes the job testable.
8. **When must the frontend keep its idempotency key, and when replace it?**
   Suggested: keep it when the result is unknown (no answer, 502), because the order may exist and a retry must find it.
   Replace it after a final answer, because the next try is a new attempt.

## Open questions and ideas
- Cleanup for a checkout that crashes midway and leaves stock reserved (issue #97, M7).
- CI download robustness (issue #98).
- Admin-initiated refunds and order processing (M6).
- Events through a queue and a saga instead of direct HTTP calls between Order and Payment (M7).
- Per-service internal keys and a rotating webhook secret.
- Stripe test mode as a possible extra, later.
