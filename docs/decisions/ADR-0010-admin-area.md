# ADR-0010: Admin area, fulfilment states, account status and audit log

- **Status:** Accepted
- **Date:** 2027-01

## Context
M6 makes the shop operable: an admin needs to see how the shop is doing, process orders, refund, manage accounts, and
leave a trail of what was done. Each service owns its database, and there is still no event system (M7). So each admin
feature has to be built from what the owning service can answer by itself, and the BFF must stay free of business rules.

## Decision
1. **Dashboard numbers come from summaries in the owning services.**
   - Order answers "order counts per status" and "revenue". Revenue is paid orders minus refunded orders, computed with
     `BigDecimal` from Order's own stored totals in LKR, so it equals what customers actually paid.
   - Auth answers "customer counts". Catalog answers "low-stock products".
   - All are admin-only endpoints using aggregate SQL (counts and sums, no loading of rows).
   - The BFF calls them in parallel with short timeouts and shapes one answer. If a service is down, the other parts
     still show and that part is marked unavailable.
   - No service reads another service's tables, and the BFF computes nothing.
2. **Order fulfilment.** States after payment: `PAID → PROCESSING → SHIPPED → DELIVERED`, forward only.
   - Every other transition is refused with 409. The change is a conditional `UPDATE` on the expected current status,
     so two admins clicking at once cannot both win.
   - An admin can refund a `PAID` or `PROCESSING` order with the M5 refund flow (Payment refunds first, then the stock
     goes back). The customer's own cancel and refund keep working for the same two states.
   - A `SHIPPED` or `DELIVERED` order can no longer be cancelled or refunded (returns are out of scope).
   - **Refund claim.** A refund calls Payment first and changes the status afterwards, so an admin could ship the order
     in between. To prevent that, a refund first sets `refund_claimed` on the order in one conditional update, and
     every fulfilment move refuses an order that has the flag (409). If the refund call fails, the flag stays: the
     money state is unknown, so the order must not ship until a retry finishes the refund. This was added while
     building the fulfilment states (#128).
3. **Account status.** Users get `status`, `ACTIVE` or `LOCKED`, separate from role.
   - A locked user cannot log in or refresh a token, and locking revokes their refresh tokens.
   - An access token that was already issued stays valid until it expires (short-lived, see ADR-0005). This is a known
     limit: a locked user may keep using the shop for a few minutes.
   - An admin cannot lock themselves or another admin, so the shop can never lock out its last admin by mistake.
4. **Audit log in each service.** Auth, Order and Catalog each keep an append-only `audit_log` in their own database
   (actor user id, action, target, details, time).
   - The entry is written in the **same transaction** as the change, so an action cannot happen unrecorded and a failed
     action leaves no entry.
   - The actor comes from the verified token, never from the request body.
   - There is no update or delete API. Only admins can read the log.
   - The BFF merges the three logs by time for the admin page.

## Alternatives considered
- **A reporting database copy, or reading other services' tables:** breaks the rule that a service owns its data, and a
  copy needs syncing (M7 at the earliest).
- **Computing dashboard numbers in the BFF:** the BFF would need the rules for what counts as revenue. Business logic
  belongs in services.
- **More states (packing, returned):** more UI and rules, for a demo shop with no warehouse or returns. They can be added
  later.
- **A `REFUNDING` status instead of the flag, or a database lock held during the Payment call:** a new status must
  be handled by every screen and by the transition table, and a lock would stay open during a network call.
- **Refund allowed after shipping:** a shipped order needs a return flow, which is out of scope.
- **Deleting accounts instead of locking:** deleting loses the order history and the audit trail. Locking is reversible.
- **A token blocklist so locking works at once:** every service would have to check it on every call. The cost is not
  worth it for a demo. A short token lifetime is the simple answer.
- **One central audit service (or a central log in Auth):** every admin action would need a second call across services.
  A failed call either loses the entry or blocks the action, and there is no shared transaction. It also makes Auth a
  dependency of every other service.
- **Audit entries from the BFF:** the BFF does not know whether the change really happened.
- **Logging only to files:** hard to filter and page, and not protected from edits by the same account that runs the
  service.

## Consequences
- (+) Dashboard and audit work without cross-database reads, and each service stays testable on its own.
- (+) An admin action is always recorded, and the record cannot disagree with the change.
- (+) Two admins cannot push an order through an invalid transition.
- (−) A locked user can act for a few minutes until the access token expires.
- (−) The audit page is a merge of three logs: three calls, and a service that is down shows a gap. There is no single
  total order, only timestamps.
- (−) Revenue is the sum of Order's own records. If Payment and Order ever disagreed after a crash, the dashboard would
  follow Order. Events and a saga (M7) address that.
- (−) Three audit tables with the same shape (a small amount of repeated code).
