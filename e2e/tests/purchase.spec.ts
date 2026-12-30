import { expect, test } from "@playwright/test";

// The whole purchase flow in a real browser: register, log in, browse, add to cart, check out, see the order in the
// history, and cancel it at the end (the stock goes back, so a second run starts from the same state).
// The test creates its own customer, so it needs no seeded data except the demo catalog.
test("a new customer registers, buys a product and sees the order", async ({ page }) => {
  const email = `e2e-${Date.now()}-${Math.floor(Math.random() * 1e6)}@example.com`;
  const password = "E2e-pass-1x";
  const product = "Wireless Optical Mouse";

  // Register, then log in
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

  // Browse: search the catalog and open the product
  await page.goto("/");
  await page.getByLabel("Search").fill("Optical Mouse");
  await page.getByRole("button", { name: "Apply" }).click();
  await page.getByRole("link", { name: new RegExp(product) }).click();
  await expect(page.getByRole("heading", { name: product })).toBeVisible();

  // Add 2 to the cart
  await page.getByLabel("Quantity").selectOption("2");
  await page.getByRole("button", { name: "Add to cart" }).click();
  await expect(page.getByText("Added to your cart.")).toBeVisible();
  await expect(page.getByRole("link", { name: "Cart (2)" })).toBeVisible();

  // The cart page shows the line and a total that the backend calculated
  await page.getByRole("link", { name: "Cart (2)" }).click();
  await expect(page.getByText(product)).toBeVisible();
  const cartTotal = (await page.getByTestId("cart-total").innerText()).trim();
  expect(cartTotal).toMatch(/\d/);
  await page.getByRole("link", { name: "Proceed to checkout" }).click();

  // Check out with a delivery address
  await expect(page.getByRole("heading", { name: "Checkout" })).toBeVisible();
  await expect(page.getByTestId("checkout-total")).toHaveText(cartTotal);
  await page.getByLabel("Full name").fill("E2E Tester");
  await page.getByLabel("Address line 1").fill("1 Test Road");
  await page.getByLabel("City").fill("Colombo");
  await page.getByLabel("Phone").fill("0771234567");
  await page.getByRole("button", { name: "Place order" }).click();

  // Payment page (demo): the same total and the cart is empty again. Success is the default outcome.
  await expect(page.getByRole("heading", { name: /Pay for order #\d+/ })).toBeVisible();
  await expect(page.getByTestId("order-total")).toHaveText(cartTotal);
  await expect(page.getByRole("link", { name: "Cart (0)" })).toBeVisible();
  await page.getByRole("button", { name: /^Pay / }).click();

  // Confirmation: the order is paid, for the same total
  await expect(page.getByRole("heading", { name: /Your order is paid/ })).toBeVisible();
  await expect(page.getByTestId("order-total")).toHaveText(cartTotal);

  // The order shows in the history, and its detail says Paid
  await page.getByRole("link", { name: "My orders" }).first().click();
  await expect(page.getByRole("heading", { name: "My orders" })).toBeVisible();
  await page.getByRole("link", { name: /^Order #\d+$/ }).first().click();
  await expect(page.getByText("Paid", { exact: true })).toBeVisible();
  await expect(page.getByText(product)).toBeVisible();

  // Clean finish: refund the order, so the stock is back for the next run
  await page.getByRole("button", { name: "Refund order" }).click();
  await page.getByRole("button", { name: "Yes, refund order" }).click();
  await expect(page.getByText("Refunded", { exact: true })).toBeVisible();
});
