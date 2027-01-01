import { expect, test, type Page } from "@playwright/test";

// The payment flows of M5 in a real browser (ADR-0009). Each test makes its own customer, buys one product and ends
// with a refund, so the stock is back for the next run. The "Success" outcome is covered by purchase.spec.ts too.
const product = "Wireless Optical Mouse";

async function signUpAndCheckOut(page: Page): Promise<void> {
  const email = `e2e-pay-${Date.now()}-${Math.floor(Math.random() * 1e6)}@example.com`;
  const password = "E2e-pass-1x";

  await page.goto("/register");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Register" }).click();
  await expect(page.getByRole("heading", { name: "Account created" })).toBeVisible();
  await page.getByRole("link", { name: "Log in" }).click();
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByRole("link", { name: "Cart (0)" })).toBeVisible();

  await page.goto("/");
  await page.getByLabel("Search").fill("Optical Mouse");
  await page.getByRole("button", { name: "Apply" }).click();
  await page.getByRole("link", { name: new RegExp(product) }).click();
  await page.getByRole("button", { name: "Add to cart" }).click();
  await expect(page.getByRole("link", { name: "Cart (1)" })).toBeVisible();
  await page.getByRole("link", { name: "Cart (1)" }).click();
  await page.getByRole("link", { name: "Proceed to checkout" }).click();

  await page.getByLabel("Full name").fill("E2E Payer");
  await page.getByLabel("Address line 1").fill("1 Test Road");
  await page.getByLabel("City").fill("Colombo");
  await page.getByLabel("Phone").fill("0771234567");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: /Pay for order #\d+/ })).toBeVisible();
}

async function refundFromOrderDetail(page: Page): Promise<void> {
  await page.getByRole("link", { name: "My orders" }).first().click();
  await page.getByRole("link", { name: /^Order #\d+$/ }).first().click();
  await page.getByRole("button", { name: "Refund order" }).click();
  await page.getByRole("button", { name: "Yes, refund order" }).click();
  await expect(page.getByText("Refunded", { exact: true })).toBeVisible();
}

test("a declined payment can be tried again and then succeeds", async ({ page }) => {
  await signUpAndCheckOut(page);

  // The bank says no: the order stays open and the page says how many attempts were declined
  await page.getByRole("radio", { name: /Declined/ }).check();
  await page.getByRole("button", { name: /^Pay / }).click();
  await expect(page.getByText(/Payment declined \(1 declined so far\)/)).toBeVisible();
  await expect(page.getByRole("heading", { name: /Pay for order #\d+/ })).toBeVisible();

  // A second try with Success pays the same order
  await page.getByRole("radio", { name: /Success/ }).check();
  await page.getByRole("button", { name: /^Pay / }).click();
  await expect(page.getByRole("heading", { name: /Your order is paid/ })).toBeVisible();

  await refundFromOrderDetail(page);
});

test("a paid order can be refunded and shows as refunded", async ({ page }) => {
  await signUpAndCheckOut(page);
  await page.getByRole("button", { name: /^Pay / }).click();
  await expect(page.getByRole("heading", { name: /Your order is paid/ })).toBeVisible();

  await refundFromOrderDetail(page);

  // A refunded order cannot be refunded or cancelled again
  await expect(page.getByRole("button", { name: "Refund order" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: /Cancel order/ })).toHaveCount(0);
});
