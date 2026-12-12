# M3 — Browse the catalog: learning note

Status: **draft written with Claude's help. The self-check answers below are suggestions: rewrite them in your own
words before you consider M3 learned.**

## What was built
Anyone can find and view products, and admins can manage them:

```
Browser ──cookie──▶ Nginx ──▶ BFF ──(admin only: access token)──▶ Catalog service ──▶ catalog_db
 (React app:          │        allowlists parameters,               checks the token itself
  list, detail,       │        passes status and body through       with Auth's public key
  admin pages)        └─ serves the React app
```

- **Catalog service:** 5 categories and 100 seeded products. Reading is public. `/api/v1/admin/**` needs a valid token
  with the `ADMIN` role, which Catalog verifies itself (RS256, expiry, issuer) using only Auth's public key. Delete is a
  soft delete (`active = false`), so a product can be restored. Lists are always pages, size capped at 50.
- **BFF:** only forwards. It chooses which query parameters travel, allows numeric ids only, adds the admin's token on
  the server side and returns Catalog's answer unchanged (502 if Catalog is down). No business logic.
- **Frontend:** a product list with search, category and price filters and paging (the search lives in the URL, so a page
  can be bookmarked and the back button works), a detail page, and admin pages to list, add, edit, delete and restore.
  Prices are shown from the server's value and never calculated in the browser.
- **Tests:** 100 in Catalog, 55 in the BFF, 84 in the frontend, and a smoke script that runs the whole flow through the
  real stack in CI, including "an admin edits a product and a visitor sees the change".

## What was hard, and what it taught
| Problem | Root cause | Lesson |
|---|---|---|
| A slow, cancelled request could overwrite newer results on the list page | A successful answer that arrived after its request was aborted still updated the screen. | A test for the stale answer found it. Concurrency bugs in UIs need a test that makes the slow answer arrive last. |
| `findByRole("status")` found two elements in a test | The HTML `<output>` element has an implicit `status` role, as does a notice region. | Roles come from the element too, not only from `role=`. Prefer a plain element when you do not want the role. |
| The "expired token" test could not create its token | I set the expiry before the issue time, which the encoder rejects. | Build the test fixture the way the real thing is built: issue it in the past, then let it expire. |
| CI failed with `429` from Maven Central and `500` from Docker Hub | Many parallel builds download from shared runner addresses, and a `pom.xml` change also invalidates the Maven cache. | A red job is not always your code. Read the log first, then re-run. Retry or cache is a later, planned fix (a backlog item). |
| The PR form looked unchanged after I clicked "Create pull request" | The page took a few seconds to move to the new PR. | Verify the result (the page title and URL), not the click. |

## Self-check (rewrite in your own words)
1. **Why is the page size capped at 50, and why is a larger `size` capped instead of refused?**
   Suggested: an uncapped page lets one request read the whole table and use a lot of memory. Capping is friendlier than
   a 400 for a harmless request, and the answer still says which `size` was used.
2. **Why does Catalog verify the token itself instead of trusting a header from the BFF?**
   Suggested: a header can be forged by anything that can reach Catalog. A signed token can only be created by Auth, and
   Catalog needs just the public key to check it. If the BFF or the network is ever wrong, Catalog still refuses.
3. **Why is delete a soft delete?**
   Suggested: later, orders will refer to products. A hard delete would break those rows or lose history. `active = false`
   hides the product from the shop and keeps the row, and it can be restored.
4. **Why does the price travel as text in the form and never get calculated in the browser?**
   Suggested: floating point cannot hold money exactly, and the browser is not trusted. The backend uses `BigDecimal`
   and `DECIMAL`, and totals are computed there. The browser only formats the value it was given.
5. **Why does the form check the input if Catalog checks it again?**
   Suggested: the form check saves a round trip and gives instant help, but anyone can skip the form and call the API.
   Catalog's check is the one that counts. The form shows Catalog's field errors too.
6. **Why must every list endpoint be paged, and why do equal values sort by id?**
   Suggested: paging keeps answers small. If two products have the same price, the database may order them differently
   on each call, so a product could appear on two pages or none. A tie-breaker on id makes the order stable.

## Open questions and ideas
- Optimistic locking, so two admins cannot silently overwrite each other.
- Full-text search instead of `LIKE '%text%'`, once there are many products.
- Category management and image upload (and a CDN), possibly later.
- Caching of the public list (M7).
- Making CI robust against flaky downloads (retry, or a cache that survives `pom.xml` changes).
- The same token guard for Cart, Order and Payment with their first real APIs.
