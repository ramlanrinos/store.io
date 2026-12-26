import { defineConfig, devices } from "@playwright/test";

// End-to-end tests run in a real browser against the running Docker Compose stack, through Nginx, exactly like a
// customer would use the shop. Start the stack first (docker compose up --build -d), see e2e/README.md.
export default defineConfig({
  testDir: "./tests",
  // The tests share one database, so they run one after another. A failing test is not retried: a retry would hide
  // a flaky test instead of showing it.
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : [["list"]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:8080",
    // Kept only when a test fails: a screenshot and a trace (open it with: npx playwright show-trace <trace.zip>).
    screenshot: "only-on-failure",
    trace: "retain-on-failure",
    video: "off",
  },
  // One browser is enough for now (cross-browser runs are out of scope).
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
