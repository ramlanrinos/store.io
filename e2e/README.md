# End-to-end tests (Playwright)

A real browser (Chromium) uses the shop through Nginx and the BFF, against the running Docker Compose stack, exactly like a
customer. It is the only place where the React app, Nginx, the BFF, the services and the databases are tested together in a
browser. (`scripts/smoke-test.sh` does the same with `curl`, without a browser.)

## What it covers
`tests/payment.spec.ts` (M5), two tests, each with its own customer and ending with a refund: a declined payment is shown
("1 declined so far"), a second try with Success pays the same order; and a paid order is refunded and then offers no
refund or cancel button. The Success outcome and the refund are also part of the purchase test below.

`tests/purchase.spec.ts`, one test: a new customer registers and logs in, searches the catalog, opens a product, adds 2 to the
cart, sees the cart total, checks out with a delivery address, sees the confirmation (the same total, the cart empty again),
finds the order in "My orders", opens it, and cancels it. The page totals are compared with each other, never calculated by the
test. Not covered on purpose: admin flows, other browsers, visual regression.

The test creates its own customer (a new email every run) and cancels its order at the end, so the stock is back and a second
run starts from the same state. Cancelled orders stay in the Order database, which does not affect later runs.

## Run it locally
1. Start the stack with a `.env` that has the JWT keys and `INTERNAL_API_KEY` (see the root README):
   ```bash
   docker compose up --build -d
   ```
2. Install the test tools and the browser once (the browser download is a few hundred MB, stored in `~/.cache/ms-playwright`):
   ```bash
   cd e2e
   npm ci
   npx playwright install chromium
   ```
3. Run the test:
   ```bash
   npx playwright test
   ```
The app is expected at `http://localhost:8080`. Use `E2E_BASE_URL=http://host:port npx playwright test` for another address.
The BFF allows 10 register/login calls a minute per address, so wait a minute if you run it many times in a row.

## When a test fails
Playwright keeps a screenshot and a trace of the failed test in `e2e/test-results/`, plus an HTML report in
`e2e/playwright-report/` (both are ignored by Git). Open a trace (a step-by-step recording with the page, network and console):
```bash
npx playwright show-trace test-results/<test-folder>/trace.zip
```
In CI the same two folders are uploaded as the artifact `playwright-failure` (kept 7 days) on the run's summary page.

## CI
The job `e2e test (Playwright)` in `.github/workflows/ci.yml` starts a fresh stack with throwaway keys (like the smoke test job),
installs Chromium and runs the test. Making it a required check is a branch protection setting, which is changed separately.
