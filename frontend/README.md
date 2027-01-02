# frontend

The React app for store.io: the customer storefront and, later, the admin area (one app, role-based routing, see ADR-0003).

- **Stack:** React 19, TypeScript 5 (strict), Vite, Tailwind CSS 4, Vitest + Testing Library, npm (see ADR-0004)
- **Talks to:** the Node.js BFF only (never directly to the Spring Boot services)
- **Status:** register, login and role-based pages (issue #38), the "System status" page and the public storefront (issue #61): product list with search, filters, sorting and paging, and a product detail page. Admin product management (issue #62): list, add, edit, delete (soft) and restore. Cart (M4): "Add to cart" on the product page, the cart page and a cart count in the header. Checkout (issue #82): checkout with a delivery address, the order confirmation, order history, and order detail with cancel.

## Pages and routing
Routing uses `react-router`. A visitor, a customer and an admin see different pages:

| Path | Who | What |
|---|---|---|
| `/login`, `/register` | visitors | forms; a signed-in user is sent to their home page |
| `/` | everyone | storefront: product list with search, filters, sort and paging |
| `/products/{id}` | everyone | product detail |
| `/admin` | ADMIN | admin dashboard (order counts per status, revenue, customers, low-stock count; period selector) |
| `/admin/low-stock` | ADMIN | active products with 5 or fewer items left, each with a link to its edit page |
| `/admin/orders` | ADMIN | all orders, newest first; status and customer-id filters and paging (kept in the URL) |
| `/admin/orders/{id}` | ADMIN | one order as Order sends it, with the valid next step, "Refund order" (asks first) and a link to the customer's orders |
| `/admin/users` | ADMIN | all accounts, newest first; role and status filters and paging (in the URL); Lock and Unlock, each after a confirmation |
| `/admin/audit` | ADMIN | the merged audit log (Auth, Order, Catalog), newest first; service, action and actor filters; read-only |
| `/admin/products` | ADMIN | all products including inactive; search, category and status filters, paging; Delete (asks first) and Restore |
| `/admin/products/new`, `/admin/products/{id}/edit` | ADMIN | one form for adding and editing a product |
| `/cart` | CUSTOMER | the cart: change quantity, remove, line totals and the total |
| `/checkout` | CUSTOMER | order summary and delivery address, "Place order" |
| `/orders/:id/pay` | CUSTOMER | payment page (demo): pick Success, Declined or Delayed and pay; retry after a decline; waits and polls for a delayed payment |
| `/orders/:id/confirmation` | CUSTOMER | "Your order is paid" (or "placed, awaiting payment" with a Pay now link); loads the order, so a refresh works |
| `/orders` | CUSTOMER | my orders, newest first, paged (`?page=`) |
| `/orders/:id` | CUSTOMER | one order with its payment state and payment history; "Pay now" while unpaid, "Cancel order" while unpaid, "Refund order" once paid (both ask first) |
| `/status` | everyone | system status |

**Admin area (M6).** Everything under `/admin` is one lazily loaded chunk (`src/admin/AdminRoutes.tsx`, loaded with
`React.lazy` and `Suspense` in `App.tsx`), so visitors and customers never download it. It has its own layout: a
navigation (Dashboard, Orders, Users, Products, Audit log) and the admin's role with the first 8 characters of the
account id (the email is not known to the browser yet). The dashboard calls `/bff/admin/dashboard` once. Every number
is sent by the backend and only formatted here: revenue (gross, refunded, net), order counts per status and customer
counts are never added up or subtracted in the browser. A part the BFF marks `UNAVAILABLE` shows "This part is not
available right now" in its own box while the others still show; a failed call shows an error with "Try again". The
low-stock box shows the count and links to `/admin/low-stock`, which lists the products (`/bff/admin/low-stock`). The
role redirect is a convenience only: the BFF and the services enforce the role. `npm run build` ends with
`scripts/check-admin-chunk.mjs`, which fails if the admin code is not in its own file or if `index.html` loads that file
up front.

**Admin orders.** The list and the detail call `/bff/admin/orders*`. The detail shows the order exactly as Order sends it
(totals and line totals are never added up here), the customer, and the live payment id. Each status gets only the
button for its valid next step: `PAID` "Start processing", `PROCESSING` "Mark as shipped", `SHIPPED` "Mark as delivered".
"Refund order" is offered for `PAID` and `PROCESSING` only, and asks for confirmation first. While Order reports a refund
in progress the move buttons are hidden. The buttons are a convenience: Order checks every move and answers `409` to a
wrong one. On a `409` (for example another admin moved the order first) the page shows Order's own message and loads the
order again, so the buttons match what Order holds. After a successful action the page shows the order Order sent back.
The payment's transaction list is not shown: Payment lets only the customer read it (a later task).

**Admin users and audit log.** The users page calls `/bff/admin/users*` (Auth pages its lists as `items` and
`totalItems`). A Lock button is drawn only for an active customer that is not the signed-in admin; admin rows and the
admin's own row have none, and Unlock is drawn for any locked account. Both ask first. Auth decides who may be locked: a
`409` shows Auth's own message, and the list is reloaded after every action. The audit page calls `/bff/admin/audit`
(the BFF merges the three logs). Each row has the time, service, actor (first 8 characters of the id, click to filter by
that actor), action, target and details. The action filter lists the actions of the chosen service. The page is
read-only: the log is append-only, so it has no edit or delete control. The BFF reaches only the newest 100 entries of
each log, so paging stops there (`(page + 1) * 20 <= 100`), and a log the BFF could not read is named in a notice so the
list is never silently incomplete.

The storefront is public: visitors, customers and admins all browse at `/`. The whole search lives in the URL
(`/?q=mouse&categoryId=1&minPrice=100&sort=price,asc&page=2`), so back, forward, refresh and shared links work. The
page reads `/bff/catalog/*` only; searching, sorting, paging and money are done by Catalog. Prices are formatted as LKR
for display and never calculated in the browser. A product without an image shows a placeholder. While a new page loads,
the old one stays on screen, and a slow old answer can never replace a newer one (the old request is cancelled).

Admin pages call `/bff/admin/products` (the BFF checks the ADMIN session, Catalog checks the role again). Delete is a soft
delete: the product is hidden from the shop and can be restored. Every write is sent as JSON, even an empty `{}`. The
form checks the same rules as Catalog (name up to 160 characters, price 0 or more with at most 2 decimals and 10 digits
before the point, whole-number stock, an `http`/`https` image address) so an obvious mistake needs no round trip, but
those checks are only a convenience: Catalog decides, and its field errors are shown next to the fields. The price is
sent as a number built from text that passed the check, so it is exact, and the browser never calculates with money. An
expired session shows "Your session has expired" with a link to log in.

**Cart (customers only).** The product page shows a quantity (1 to 10) and "Add to cart" to a signed-in customer, "Sign in to add to cart" to a visitor, and nothing to an admin; a product that is out of stock has a disabled button. The header shows "Cart (n)" to customers. All of it goes through `/bff/cart*`: names, current prices, stock, line totals, the cart total and the item count come from the backend and are only formatted here, never calculated. After every change (add, quantity, remove) the app asks for the cart again, and the cart page also asks again on every visit, because stock and prices change. A product that is no longer sold is marked "No longer available", has only Remove and is not in the total. A line with more units than the stock shows "Only N left in stock" (or "Out of stock"). The page has loading, empty and error (with "Try again") states, and a failed change shows a message such as "Your cart is full". Cart errors have their own messages (`describeCartError`), because the login messages in `describeError` would be wrong here. The cart page ends with "Proceed to checkout".

**Checkout and orders (customers only).** The checkout page shows the cart as the backend sends it and a delivery address form (name, address line 1, optional line 2, city, phone). The browser checks the obvious rules first (required, maximum lengths, phone format) and shows a message next to each field; these checks are only a convenience, and field errors from the backend are shown too. "Place order" cannot send two orders: a ref flag is set at once on the first submit (state would be too slow for a quick double click) and the button is disabled while the request runs. If the shop answers 409 "Insufficient stock", the page lists each short product ("you asked for 5, but only 2 left") with a link back to the cart, and nothing was ordered. A product that is no longer sold blocks checkout with a link to the cart. Each checkout attempt has one random `Idempotency-Key`, so Order creates at most one order for it. The key is kept when we do not know how an attempt ended (no answer, 500 or 502, "still in progress"), so pressing "Place order" again is safe and returns the same order. It is replaced after a final answer (a stock problem, a validation error, "already failed", a busy shop), because the next try is a new attempt. After success the cart is loaded again (the backend emptied it) and the customer goes to the payment page. The order list and detail show the status, the price paid per line and the total exactly as sent; "Cancel order" appears only for an unpaid order with no payment running, and a paid order shows "Refund order" instead. Both ask first and then show the order as the backend returns it. A checkout that failed for stock is stored as a cancelled order with no lines and shows in the list as Cancelled. Someone else's order, an unknown id and a non-numeric id all show "Order not found"; a non-numeric id makes no request.

On start the app calls `GET /bff/auth/me`; `401` means visitor. Login and register go through the BFF, which sets an
HttpOnly cookie. The app never sees or stores a token. Every POST is sent as JSON (even an empty `{}`), because the BFF's
CSRF guard rejects other content types. **The redirects are convenience only:** the BFF and the services enforce roles.

**Paying (demo, ADR-0009).** The payment page has no card fields and says it is a demo. The customer only picks the outcome (Success, Declined, Delayed); the browser sends just that choice, because Order uses its own stored total and builds its own idempotency key. "Pay" cannot send two requests (a ref flag plus a disabled button), and a retry after a decline is a new attempt automatically. A paid order moves on to the confirmation page. After a decline the form stays with a message; after too many declines the order is closed and the items are back in stock. While a delayed payment is pending the page asks Order again every 2 seconds, and it stops when the order is final, when the customer leaves, or after 2 minutes. The order page lists the transactions of the order's payment (a charge, and a refund after a refund); declined attempts are not stored on the order, so they do not appear there.

## How it reaches the BFF
The app calls relative `/bff/...` paths, so the browser only ever talks to its own origin.
- **Dev:** the Vite dev server proxies `/bff` to `http://localhost:3000` (no CORS setup needed). The BFF only accepts
  POSTs whose `Origin` equals its `PUBLIC_ORIGIN`, so start it with `PUBLIC_ORIGIN=http://localhost:5173` when you
  use the dev server (the default `http://localhost:8080` is for Docker).
- **Docker (issue #11):** Nginx will serve these files and proxy `/bff` to the BFF.

## Run and test
Needs Node 24 (`.nvmrc`; with nvm run `nvm use`).
```bash
npm install
npm test            # Vitest, fetch is mocked, no BFF needed
npm run typecheck
npm run build       # typecheck + production build into dist/
npm run dev         # http://localhost:5173, start the BFF on port 3000 to see real data
```

## Docker image
```bash
docker build -t store-io/frontend:dev .
docker run --rm -p 8080:80 store-io/frontend:dev
```
The image is Nginx serving the built files, with a fallback to `index.html` for client-side routes.
The `/bff` proxy is not configured yet, so the status page shows "BFF unreachable" until issue #11.
