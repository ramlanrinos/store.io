# M4 — Cart and checkout: learning note

Status: **draft written with Claude's help. The self-check answers below are suggestions: rewrite them in your own
words before you consider M4 learned.**

## What was built
A customer can fill a cart, place an order, see it in the history and cancel it. The last item can never be sold twice:

```
Browser ─cookie─▶ Nginx ─▶ BFF ──customer's token──▶ Cart service ──▶ cart_db   (ids + quantities only)
 (cart, checkout,           (no business logic)  └──▶ Order service ──▶ order_db  (orders, lines, price snapshot)
  orders pages)                                          │ checkout
                                                         ├─1─▶ save the order as PENDING
                                                         ├─2─▶ Cart:    read the cart            (X-Internal-Key)
                                                         ├─3─▶ Catalog: reserve stock, atomically (X-Internal-Key)
                                                         ├─4─▶ store the lines and total, set CONFIRMED
                                                         └─5─▶ Cart:    clear the cart (if this fails, the order stands)
                          if stock is short: order ends CANCELLED and the answer is 409
                          cancel later:      Catalog releases the stock, order ─▶ CANCELLED
```

- **Catalog:** reserves and releases stock with one conditional `UPDATE ... SET stock = stock - n WHERE id = ? AND stock >= n`.
  Each reservation is recorded per order, so a retry is safe. The database decides who wins when two people want the last item; no application lock is needed.
- **Cart:** stores only product ids and quantities. Name, price and stock are read from Catalog when the cart is shown,
  so they can never be out of date.
- **Order:** orchestrates checkout, computes the total with `BigDecimal`, and keeps a **price snapshot** on every line, so
  a later price change does not change an old order. States: `PENDING`, `CONFIRMED`, `CANCELLED`.
- **Service-to-service calls** use the `X-Internal-Key` header (`INTERNAL_API_KEY`) and have timeouts. The internal paths
  are not reachable through Nginx.
- **BFF and frontend:** the BFF forwards with the customer's token. The frontend has the cart, checkout form,
  confirmation, history and detail pages. A ref flag blocks a double click on "Place order".
- **Tests:** Catalog 137, Cart 72, Order 66, BFF 73, frontend 135, a 95-step smoke test (including two simultaneous
  checkouts for the last item) and the first Playwright end-to-end test of a whole purchase.

## What was hard, and what it taught
| Problem | Root cause | Lesson |
|---|---|---|
| Auth user ids did not fit the code that expected numbers | Auth identifies users by UUID, not by a number. | Check the real shape of data owned by another service before you design a column for it. |
| A quantity of `1.5` was accepted | JSON numbers were converted to an integer quietly. | Validate the type at the boundary and test the odd inputs, not only the happy path. |
| Two tests matched the same text, and some matched two links named "My orders" | The same text appears in the header and in the page body. | Make queries specific (a role plus a name, or `getAllBy`), and fake slow answers on purpose so the loading state is visible. |
| The smoke test showed 61 failures when I ran it five times in minutes | The BFF limits register and login to 10 calls a minute (429), the limiter doing its job. | Read the first failing response before suspecting the script. The test now waits and retries once. |
| The Docker daemon was down when I started tests | Docker Desktop had stopped. | Check the tool is running before reading a test failure as a code failure. |
| CI on `main` failed in a service I had not touched | Maven Central answered `429` while downloading packages. | A red job is not always your code. Read the log, then re-run. A retry or cache is backlog work. |
| The last item could be sold twice in a simple design | "Read the stock, then write it" lets two requests read the same number. | Move the decision into one atomic database statement, and prove it with a test that runs both requests at once. |

## Self-check (rewrite in your own words)
1. **Why does Cart store only product ids and quantities?**
   Suggested: Catalog owns names, prices and stock, and a service must not copy another service's data. Reading them
   when the cart is shown means the cart always shows current values, and there is nothing to keep in sync.
2. **Why does an order keep a price snapshot?**
   Suggested: an order is a record of what the customer agreed to pay. If the catalog price changes later, the old
   order must still show the old price, so the price is copied into the order line at checkout.
3. **Why is stock reserved before the order is confirmed?**
   Suggested: if we confirmed first and reserved later, we could confirm an order that we cannot fulfil. Reserving first
   means a failure leaves, at worst, stock that we release again.
4. **How is the last-item race decided?**
   Suggested: by one conditional `UPDATE` (`stock >= n`). The database serialises the two updates; one changes a row and
   the other changes none, so it gets a 409. No read-then-write gap exists.
5. **Why does the double-click guard use a ref and not only state?**
   Suggested: state updates are applied on the next render, so a second click in the same moment still sees the old
   value. A ref changes immediately. The backend guard (an idempotency key) arrives in M5.
6. **Why do internal calls use a shared key, and what are its limits?**
   Suggested: Catalog and Cart must refuse anyone who is not Order, even from inside the network. A shared key is the
   simplest version. Its limits: one key for everyone, no rotation, and a leak exposes every internal path.
7. **What would idempotency add to checkout?**
   Suggested: the client sends a unique key with the request, and the server stores the result under it. A repeat (a
   retry, or two tabs) returns the first result instead of creating a second order.

## Open questions and ideas
- An idempotency key for checkout, so the same customer cannot create two orders by accident (M5).
- A cleanup job for stock that stays reserved if Order crashes mid-checkout (M7).
- Do failed-stock checkouts need to appear in "My orders" at all, or only be a message?
- One shared token guard library instead of three copies, and per-service internal keys.
- Return to the product page after login.
- Making CI robust against download limits (retry, or a cache that survives `pom.xml` changes).
