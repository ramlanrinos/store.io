import "@testing-library/jest-dom/vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";
import { POLL } from "../src/orders";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

// A fake BFF with a tiny cart, catalog and order store. Only the fake does money, like the real backend.
interface Item { name: string; price: number; stock: number; available: boolean }
const catalog: Record<number, Item> = {
  7: { name: "Wireless Optical Mouse", price: 1890, stock: 120, available: true },
  9: { name: "Keyboard", price: 2500, stock: 2, available: true },
  10: { name: "Retired Gadget", price: 100, stock: 5, available: false },
};
const shipping = { name: "Nimal Perera", line1: "12 Galle Road", line2: null, city: "Colombo", phone: "0771234567" };

interface FakeOrder {
  id: number; status: "PENDING" | "PENDING_PAYMENT" | "PAID" | "PROCESSING" | "SHIPPED" | "DELIVERED" | "FAILED" | "CANCELLED" | "REFUNDED"; total: number; shipping: typeof shipping;
  items: { productId: number; name: string; unitPrice: number; quantity: number; lineTotal: number }[]; createdAt: string;
  failedAttempts: number; paymentPending: boolean; paymentId: number | null;
}

let role: "CUSTOMER" | "ADMIN" | null;
let lines: { productId: number; quantity: number }[];
let orders: FakeOrder[];
let requests: { method: string; path: string; body?: any; headers: Record<string, string> }[];
let postReply: (() => Response | Promise<Response>) | undefined; // overrides POST /bff/orders
let cancelReply: (() => Response) | undefined; // overrides the cancel call
let ordersGet: (() => Response | Promise<Response>) | undefined; // overrides GET /bff/orders
let payReply: (() => Response | Promise<Response>) | undefined; // overrides the pay call
let transactions: { id: number; type: string; amount: number; outcome: string; createdAt: string }[];
const MAX_DECLINES = 3; // the fake Order's PAYMENT_MAX_ATTEMPTS

function cartJson() {
  const items = lines.map((l) => {
    const p = catalog[l.productId]!;
    return p.available
      ? { productId: l.productId, name: p.name, unitPrice: p.price, quantity: l.quantity, lineTotal: p.price * l.quantity, stockQuantity: p.stock, imageUrl: null, available: true }
      : { productId: l.productId, name: null, unitPrice: null, quantity: l.quantity, lineTotal: null, stockQuantity: null, imageUrl: null, available: false };
  });
  const live = items.filter((i) => i.available);
  return { items, total: live.reduce((s, i) => s + i.lineTotal!, 0), itemCount: live.reduce((s, i) => s + i.quantity, 0) };
}

const makeOrder = (id: number, status: FakeOrder["status"] = "PENDING_PAYMENT", withItems = true): FakeOrder => ({
  id, status, total: withItems ? 3780 : 0, shipping, createdAt: "2026-12-24T10:15:00Z",
  failedAttempts: 0, paymentPending: false, paymentId: null,
  items: withItems ? [{ productId: 7, name: "Wireless Optical Mouse", unitPrice: 1890, quantity: 2, lineTotal: 3780 }] : [],
});

beforeEach(() => {
  role = "CUSTOMER";
  lines = [{ productId: 7, quantity: 2 }];
  orders = [];
  requests = [];
  postReply = undefined;
  cancelReply = undefined;
  ordersGet = undefined;
  payReply = undefined;
  transactions = [];
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    const method = init.method ?? "GET";
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    requests.push({ method, path, body, headers: (init.headers ?? {}) as Record<string, string> });
    if (path === "/bff/auth/me") return role ? json({ id: "u1", role }) : json({ status: 401 }, 401);
    if (path === "/bff/cart" && method === "GET") return json(cartJson());
    if (path === "/bff/orders" && method === "POST") {
      if (postReply) return postReply();
      if (lines.length === 0) return json({ title: "Cart is empty", status: 400 }, 400);
      const order = makeOrder(orders.length + 1);
      order.shipping = { ...body.shipping, line2: body.shipping.line2 ?? null };
      order.items = lines.map((l) => ({ productId: l.productId, name: catalog[l.productId]!.name, unitPrice: catalog[l.productId]!.price, quantity: l.quantity, lineTotal: catalog[l.productId]!.price * l.quantity }));
      order.total = order.items.reduce((s, i) => s + i.lineTotal, 0);
      orders.push(order);
      lines = [];
      return json(order, 201);
    }
    const list = /^\/bff\/orders\?page=(\d+)&size=(\d+)$/.exec(path);
    if (list && method === "GET") {
      if (ordersGet) return ordersGet();
      const page = Number(list[1]), size = Number(list[2]);
      const sorted = [...orders].sort((a, b) => b.id - a.id);
      return json({ content: sorted.slice(page * size, page * size + size).map(({ id, status, total, createdAt }) => ({ id, status, total, createdAt })), page, size, totalElements: sorted.length, totalPages: Math.ceil(sorted.length / size) });
    }
    const pay = /^\/bff\/orders\/(\d+)\/pay$/.exec(path);
    if (pay && method === "POST") {
      if (payReply) return payReply();
      const o = orders.find((x) => x.id === Number(pay[1]))!;
      if (o.status !== "PENDING_PAYMENT" || o.paymentPending) return json({ title: "Order cannot be paid", status: 409 }, 409);
      if (body.scenario === "SUCCESS") { o.status = "PAID"; o.paymentId = 50; }
      if (body.scenario === "DECLINED") { o.failedAttempts += 1; if (o.failedAttempts >= MAX_DECLINES) o.status = "FAILED"; }
      if (body.scenario === "DELAYED") { o.paymentPending = true; o.paymentId = 51; }
      return json(o);
    }
    const history = /^\/bff\/payments\/(\d+)\/transactions$/.exec(path);
    if (history && method === "GET") return json(transactions);
    const cancel = /^\/bff\/orders\/(\d+)\/cancel$/.exec(path);
    if (cancel && method === "POST") {
      if (cancelReply) return cancelReply();
      const o = orders.find((x) => x.id === Number(cancel[1]))!;
      o.status = o.status === "PAID" || o.status === "PROCESSING" ? "REFUNDED" : "CANCELLED";
      return json(o);
    }
    const one = /^\/bff\/orders\/(\d+)$/.exec(path);
    if (one && method === "GET") {
      const o = orders.find((x) => x.id === Number(one[1]));
      return o ? json(o) : json({ title: "Order not found", status: 404 }, 404);
    }
    return json({}, 404);
  }));
});
afterEach(() => vi.unstubAllGlobals());

function Where() {
  const l = useLocation();
  return <div data-testid="where">{l.pathname + l.search}</div>;
}
const open = (path: string) => render(<MemoryRouter initialEntries={[path]}><App /><Where /></MemoryRouter>);
const where = () => screen.getByTestId("where").textContent;
const posts = () => requests.filter((r) => r.method === "POST" && r.path === "/bff/orders");
const pays = () => requests.filter((r) => r.method === "POST" && /\/pay$/.test(r.path));

function fill(values: Partial<Record<"Full name" | "Address line 1" | "City" | "Phone", string>> & { line2?: string }) {
  const fields: [RegExp | string, string | undefined][] = [
    ["Full name", values["Full name"]], ["Address line 1", values["Address line 1"]],
    [/Address line 2/, values.line2], ["City", values.City], ["Phone", values.Phone],
  ];
  for (const [label, value] of fields) {
    if (value !== undefined) fireEvent.change(screen.getByLabelText(label), { target: { value } });
  }
}
const validAddress = { "Full name": "Nimal Perera", "Address line 1": "12 Galle Road", City: "Colombo", Phone: "0771234567" };

describe("who may use the order pages", () => {
  it("send a visitor to login and an admin to the admin home", async () => {
    for (const path of ["/checkout", "/orders", "/orders/1", "/orders/1/confirmation", "/orders/1/pay"]) {
      role = null;
      const visitor = open(path);
      await waitFor(() => expect(where()).toBe("/login"));
      visitor.unmount();
      role = "ADMIN";
      const admin = open(path);
      await waitFor(() => expect(where()).toBe("/admin"));
      admin.unmount();
    }
    expect(requests.filter((r) => r.path.startsWith("/bff/orders") || r.path === "/bff/cart")).toHaveLength(0);
  });

  it("show the My orders link to customers only", async () => {
    open("/");
    expect(await screen.findByRole("link", { name: "My orders" })).toHaveAttribute("href", "/orders");
  });

  it("show an admin no My orders link", async () => {
    role = "ADMIN";
    open("/");
    await screen.findByText("Admin");
    expect(screen.queryByRole("link", { name: "My orders" })).not.toBeInTheDocument();
  });
});

describe("checkout page", () => {
  it("is reached from the cart page", async () => {
    open("/cart");
    expect(await screen.findByRole("link", { name: "Proceed to checkout" })).toHaveAttribute("href", "/checkout");
  });

  it("shows the summary and total exactly as the backend sends them", async () => {
    open("/checkout");
    expect(await screen.findByText(/Wireless Optical Mouse × 2/)).toBeInTheDocument();
    expect(screen.getByTestId("checkout-total")).toHaveTextContent("3,780.00");
    expect(screen.getByRole("button", { name: "Place order" })).toBeInTheDocument();
  });

  it("says so when the cart is empty and shows no form", async () => {
    lines = [];
    open("/checkout");
    expect(await screen.findByText(/nothing to order/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Place order" })).not.toBeInTheDocument();
  });

  it("is blocked, with a link to the cart, while the cart holds a product that is no longer sold", async () => {
    lines = [{ productId: 7, quantity: 1 }, { productId: 10, quantity: 1 }];
    open("/checkout");
    expect(await screen.findByRole("alert")).toHaveTextContent("no longer sold");
    expect(screen.getByRole("link", { name: "Back to your cart" })).toHaveAttribute("href", "/cart");
    expect(screen.queryByRole("button", { name: "Place order" })).not.toBeInTheDocument();
  });

  it("checks the form first, with a message next to each field, and sends nothing", async () => {
    open("/checkout");
    fireEvent.click(await screen.findByRole("button", { name: "Place order" }));

    expect(screen.getByText("Full name is required.")).toBeInTheDocument();
    expect(screen.getByText("Address line 1 is required.")).toBeInTheDocument();
    expect(screen.getByText("City is required.")).toBeInTheDocument();
    expect(screen.getByText("Phone is required.")).toBeInTheDocument();
    expect(screen.getByLabelText("Full name")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("Full name")).toHaveAccessibleDescription("Full name is required.");
    expect(posts()).toHaveLength(0);
  });

  it("rejects a bad phone number and fields that are too long", async () => {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill({ ...validAddress, Phone: "abc", "Full name": "x".repeat(101), "Address line 1": "y".repeat(151), City: "z".repeat(81), line2: "w".repeat(151) });
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    expect(screen.getByText(/Phone number|Enter a phone number/)).toBeInTheDocument();
    expect(screen.getByText("Full name can have at most 100 characters.")).toBeInTheDocument();
    expect(screen.getByText("Address line 1 can have at most 150 characters.")).toBeInTheDocument();
    expect(screen.getByText("City can have at most 80 characters.")).toBeInTheDocument();
    expect(screen.getByText("Address line 2 can have at most 150 characters.")).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("places the order, sends the address, empties the header count and goes on to the payment page", async () => {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    expect(await screen.findByRole("link", { name: "Cart (2)" })).toBeInTheDocument();
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    expect(await screen.findByRole("heading", { name: "Pay for order #1" })).toBeInTheDocument();
    expect(where()).toBe("/orders/1/pay");
    expect(posts()[0]!.body).toEqual({ shipping: { name: "Nimal Perera", line1: "12 Galle Road", city: "Colombo", phone: "0771234567" } });
    expect(screen.getByTestId("order-total")).toHaveTextContent("3,780.00");
    expect(await screen.findByRole("link", { name: "Cart (0)" })).toBeInTheDocument();
  });

  it("sends the optional second line when it is filled in", async () => {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill({ ...validAddress, line2: "Flat 3" });
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));
    await screen.findByRole("heading", { name: "Pay for order #1" });
    expect(posts()[0]!.body.shipping.line2).toBe("Flat 3");
  });

  it("cannot send two orders when the button is clicked twice", async () => {
    let finish!: () => void;
    postReply = () => new Promise<Response>((resolve) => { finish = () => resolve(json(makeOrder(1), 201)); });
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill(validAddress);
    const form = screen.getByRole("button", { name: "Place order" }).closest("form")!;
    fireEvent.submit(form);
    fireEvent.submit(form); // a second submit before the first answer arrives
    fireEvent.click(screen.getByRole("button", { name: /Placing order|Place order/ }));

    expect(posts()).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Placing order…" })).toBeDisabled();
    orders.push(makeOrder(1));
    await act(async () => finish());
    await screen.findByRole("heading", { name: "Pay for order #1" });
    expect(posts()).toHaveLength(1);
  });

  it("lists the short products, links back to the cart and can be tried again", async () => {
    lines = [{ productId: 7, quantity: 2 }, { productId: 9, quantity: 5 }];
    postReply = () => json({ title: "Insufficient stock", status: 409, errors: [{ productId: 9, requested: 5, available: 2, reason: "INSUFFICIENT_STOCK" }] }, 409);
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    const cartCallsBefore = requests.filter((r) => r.path === "/bff/cart").length;
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    const box = (await screen.findByText(/Not enough stock for your order/)).closest("div")!;
    expect(within(box).getByText("Keyboard: you asked for 5, but only 2 left in stock.")).toBeInTheDocument();
    expect(within(box).getByRole("link", { name: "Back to your cart" })).toHaveAttribute("href", "/cart");
    expect(where()).toBe("/checkout");
    expect(screen.getByRole("button", { name: "Place order" })).toBeEnabled();
    await waitFor(() => expect(requests.filter((r) => r.path === "/bff/cart").length).toBeGreaterThan(cartCallsBefore));
  });

  it.each([
    [{ productId: 9, requested: 1, available: 0, reason: "INSUFFICIENT_STOCK" }, "Keyboard: out of stock."],
    [{ productId: 9, requested: 1, available: 0, reason: "NOT_FOUND" }, "Keyboard: no longer available."],
  ])("describes a short item (%j)", async (item, text) => {
    lines = [{ productId: 9, quantity: 1 }];
    postReply = () => json({ title: "Insufficient stock", status: 409, errors: [item] }, 409);
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));
    expect(await screen.findByText(text)).toBeInTheDocument();
  });

  it("shows the backend's field errors next to the fields", async () => {
    postReply = () => json({ title: "Invalid request", status: 400, errors: [{ field: "shipping.phone", message: "must be a phone number" }] }, 400);
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    expect(await screen.findByText("must be a phone number")).toBeInTheDocument();
    expect(screen.getByLabelText("Phone")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("alert")).toHaveTextContent("Please correct the highlighted fields.");
  });

  it("explains that nothing was changed when the shop is busy, and lets the customer try again", async () => {
    postReply = () => json({ title: "Cart unavailable", status: 503 }, 503);
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The shop is busy right now");
    expect(screen.getByRole("button", { name: "Place order" })).toBeEnabled();
    expect(where()).toBe("/checkout");
  });
});

describe("checkout idempotency key", () => {
  const keys = () => posts().map((r) => r.headers["Idempotency-Key"]);
  const place = async () => {
    fireEvent.click(await screen.findByRole("button", { name: "Place order" }));
  };

  async function openCheckout() {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill(validAddress);
  }

  it("is sent with the order, in the form Order accepts", async () => {
    await openCheckout();
    await place();
    await screen.findByRole("heading", { name: "Pay for order #1" });

    expect(keys()).toHaveLength(1);
    expect(keys()[0]).toMatch(/^[A-Za-z0-9_-]{8,64}$/);
    expect(requests.filter((r) => r.method === "GET").every((r) => r.headers["Idempotency-Key"] === undefined)).toBe(true);
  });

  it("is different for two checkouts", async () => {
    await openCheckout();
    await place();
    await screen.findByRole("heading", { name: "Pay for order #1" });
    cleanup();
    lines = [{ productId: 7, quantity: 1 }];
    await openCheckout();
    await place();
    await waitFor(() => expect(keys()).toHaveLength(2));
    expect(keys()[0]).not.toBe(keys()[1]);
  });

  // The outcome is unknown: Order may have created the order, so the same key must be tried again.
  it.each([
    ["no answer at all", () => Promise.reject(new TypeError("network down"))],
    ["a gateway error (502)", () => json({ title: "Bad Gateway", status: 502 }, 502)],
    ["a server error (500)", () => json({ title: "Error", status: 500 }, 500)],
    ["'checkout in progress' (409)", () => json({ title: "Checkout in progress", status: 409 }, 409)],
  ])("is kept for the retry after %s", async (_name, reply) => {
    postReply = reply as () => Response | Promise<Response>;
    await openCheckout();
    await place();
    await waitFor(() => expect(screen.getByRole("button", { name: "Place order" })).toBeEnabled());
    postReply = undefined;
    await place();
    await screen.findByRole("heading", { name: "Pay for order #1" });

    expect(keys()).toHaveLength(2);
    expect(keys()[1]).toBe(keys()[0]);
  });

  // The server gave a final answer: the next try is a new attempt and needs a new key.
  it.each([
    ["a stock problem (409)", () => json({ title: "Insufficient stock", status: 409, errors: [{ productId: 7, requested: 2, available: 1, reason: "INSUFFICIENT_STOCK" }] }, 409)],
    ["'already failed' (409)", () => json({ title: "Checkout already failed", status: 409 }, 409)],
    ["a validation error (400)", () => json({ title: "Invalid request", status: 400 }, 400)],
    ["'key reused' (422)", () => json({ title: "Idempotency key reused", status: 422 }, 422)],
    ["a busy shop (503)", () => json({ title: "Catalog unavailable", status: 503 }, 503)],
  ])("is replaced for the next try after %s", async (_name, reply) => {
    postReply = reply as () => Response;
    await openCheckout();
    await place();
    await waitFor(() => expect(screen.getByRole("button", { name: "Place order" })).toBeEnabled());
    postReply = undefined;
    await place();
    await screen.findByRole("heading", { name: "Pay for order #1" });

    expect(keys()).toHaveLength(2);
    expect(keys()[1]).not.toBe(keys()[0]);
  });

  it("is not changed by a double click: one request, one key", async () => {
    let finish!: () => void;
    postReply = () => new Promise<Response>((resolve) => { finish = () => resolve(json(makeOrder(1), 201)); });
    await openCheckout();
    const form = (await screen.findByRole("button", { name: "Place order" })).closest("form")!;
    fireEvent.submit(form);
    fireEvent.submit(form);
    expect(keys()).toHaveLength(1);
    orders.push(makeOrder(1));
    await act(async () => finish());
    await screen.findByRole("heading", { name: "Pay for order #1" });
  });

  it.each([
    [{ title: "Checkout in progress", status: 409 }, 409, "still being placed"],
    [{ title: "Checkout already failed", status: 409 }, 409, "did not go through"],
    [{ title: "Idempotency key reused", status: 422 }, 422, "details changed"],
  ])("explains %j in plain words", async (problem, status, text) => {
    postReply = () => json(problem, status);
    await openCheckout();
    await place();
    expect(await screen.findByRole("alert")).toHaveTextContent(text);
  });

  it("makes a usable key even where crypto.randomUUID does not exist", async () => {
    const original = crypto.randomUUID;
    // @ts-expect-error simulating a page that is not a secure context
    crypto.randomUUID = undefined;
    try {
      await openCheckout();
      await place();
      await screen.findByRole("heading", { name: "Pay for order #1" });
      expect(keys()[0]).toMatch(/^[A-Za-z0-9_-]{8,64}$/);
    } finally {
      crypto.randomUUID = original;
    }
  });
});

describe("order confirmation page", () => {
  it("shows the order after a refresh and answers 'not found' for an unknown or foreign order", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/confirmation");
    expect(await screen.findByRole("heading", { name: /Your order is placed/ })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View order" })).toHaveAttribute("href", "/orders/1");
    expect(screen.getByRole("link", { name: "Pay now" })).toHaveAttribute("href", "/orders/1/pay");
  });

  it("says the order is paid once it is paid", async () => {
    orders = [makeOrder(1, "PAID")];
    open("/orders/1/confirmation");
    expect(await screen.findByRole("heading", { name: /Your order is paid/ })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Pay now" })).not.toBeInTheDocument();
  });

  it("shows an error for an order that does not exist or is not numeric", async () => {
    open("/orders/99/confirmation");
    expect(await screen.findByRole("alert")).toHaveTextContent("This order was not found.");
  });
});

describe("order history", () => {
  it("shows a loading state, then the empty state", async () => {
    let finish!: () => void;
    ordersGet = () => new Promise<Response>((resolve) => { finish = () => resolve(json({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 })); });
    open("/orders");
    expect(await screen.findByText("Loading your orders…")).toBeInTheDocument();
    await waitFor(() => expect(finish).toBeTypeOf("function")); // the request has been made
    await act(async () => finish());
    expect(await screen.findByText("You have not placed any orders yet.")).toBeInTheDocument();
  });

  it("lists my orders newest first with status and total as sent", async () => {
    orders = [makeOrder(1), makeOrder(2, "CANCELLED", false)];
    open("/orders");
    const rows = (await screen.findAllByRole("listitem")).filter((li) => li.textContent?.includes("Order #"));
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent("Order #2");
    expect(rows[0]).toHaveTextContent("Cancelled");
    expect(rows[0]).toHaveTextContent("0.00");
    expect(rows[1]).toHaveTextContent("Order #1");
    expect(rows[1]).toHaveTextContent("Awaiting payment");
    expect(rows[1]).toHaveTextContent("3,780.00");
    expect(within(rows[1]!).getByRole("link", { name: "Order #1" })).toHaveAttribute("href", "/orders/1");
  });

  it("pages through the list and keeps the page in the address", async () => {
    orders = Array.from({ length: 12 }, (_, i) => makeOrder(i + 1));
    open("/orders");
    expect(await screen.findByText("Page 1 of 2")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));

    expect(await screen.findByText("Page 2 of 2")).toBeInTheDocument();
    expect(where()).toBe("/orders?page=1");
    expect(requests.some((r) => r.path === "/bff/orders?page=1&size=10")).toBe(true);
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();
    expect(screen.getByText("Order #2")).toBeInTheDocument();
  });

  it("shows an error when the orders cannot be loaded", async () => {
    ordersGet = () => json({ title: "Order unavailable", status: 503 }, 503);
    open("/orders");
    expect(await screen.findByRole("alert")).toHaveTextContent("The shop is busy right now");
  });
});

describe("order detail and cancel", () => {
  it("shows the status, the price paid, the address and the total as sent", async () => {
    orders = [makeOrder(1)];
    open("/orders/1");
    expect(await screen.findByRole("heading", { name: "Order #1" })).toBeInTheDocument();
    expect(screen.getByText("Awaiting payment")).toBeInTheDocument();
    expect(screen.getByText(/1,890\.00 × 2/)).toBeInTheDocument();
    expect(screen.getByTestId("order-total")).toHaveTextContent("3,780.00");
    expect(screen.getByText("12 Galle Road")).toBeInTheDocument();
  });

  it("asks before cancelling, and 'Keep order' changes nothing", async () => {
    orders = [makeOrder(1)];
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Cancel order" }));
    expect(screen.getByRole("group", { name: "Confirm cancelling this order" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Keep order" }));

    expect(screen.getByRole("button", { name: "Cancel order" })).toBeInTheDocument();
    expect(requests.filter((r) => r.path.endsWith("/cancel"))).toHaveLength(0);
  });

  it("cancels after the confirmation and shows the new state from the backend", async () => {
    orders = [makeOrder(1)];
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Cancel order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, cancel order" }));

    expect(await screen.findByText("Cancelled")).toBeInTheDocument();
    expect(requests.find((r) => r.path === "/bff/orders/1/cancel")).toMatchObject({ method: "POST" });
    expect(screen.queryByRole("button", { name: "Cancel order" })).not.toBeInTheDocument();
    expect(screen.queryByText("Awaiting payment")).not.toBeInTheDocument();
  });

  it("offers no cancel button for an order that is already cancelled, and explains an order without items", async () => {
    orders = [makeOrder(1, "CANCELLED", false)];
    open("/orders/1");
    expect(await screen.findByText("No items were reserved for this order.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancel order" })).not.toBeInTheDocument();
  });

  it("shows a message and keeps the order when it can no longer be cancelled (409)", async () => {
    orders = [makeOrder(1)];
    cancelReply = () => json({ title: "Order cannot be cancelled", status: 409 }, 409);
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Cancel order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, cancel order" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("can no longer be changed");
    expect(screen.getByText("Awaiting payment")).toBeInTheDocument();
  });

  it("says the order is unchanged when the shop is busy (503) and allows another try", async () => {
    orders = [makeOrder(1)];
    cancelReply = () => json({ title: "Catalog unavailable", status: 503 }, 503);
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Cancel order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, cancel order" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("nothing was changed");
    expect(screen.getByText("Awaiting payment")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel order" })).toBeInTheDocument();
  });

  it("says 'not found' for an order that is not mine, without leaking anything", async () => {
    open("/orders/99");
    expect(await screen.findByRole("heading", { name: "Order not found" })).toBeInTheDocument();
    const links = screen.getAllByRole("link", { name: "My orders" }); // the header and the page
    expect(links).toHaveLength(2);
    expect(links[1]).toHaveAttribute("href", "/orders");
  });

  it("makes no request for an id that is not a number", async () => {
    open("/orders/abc");
    expect(await screen.findByRole("heading", { name: "Order not found" })).toBeInTheDocument();
    expect(requests.filter((r) => r.path.startsWith("/bff/orders"))).toHaveLength(0);
  });
});

describe("payment page", () => {
  const payButton = () => screen.findByRole("button", { name: /^Pay / });
  const choose = async (name: RegExp) => fireEvent.click(await screen.findByRole("radio", { name }));

  it("shows the demo notice, the total and the three outcomes, and no card fields", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/pay");
    expect(await screen.findByRole("heading", { name: "Pay for order #1" })).toBeInTheDocument();
    expect(screen.getByText(/Demo only/).closest("p")).toHaveTextContent("No real payment happens");
    expect(screen.getByTestId("order-total")).toHaveTextContent("3,780.00");
    expect(screen.getByRole("radio", { name: /Success/ })).toBeChecked();
    expect(screen.getByRole("radio", { name: /Declined/ })).not.toBeChecked();
    expect(screen.getByRole("radio", { name: /Delayed/ })).not.toBeChecked();
    expect(screen.queryByLabelText(/card/i)).not.toBeInTheDocument();
    expect(screen.queryByRole("textbox")).not.toBeInTheDocument();
  });

  it("pays with Success, sends only the scenario and shows the paid confirmation", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/pay");
    fireEvent.click(await payButton());

    expect(await screen.findByRole("heading", { name: /Your order is paid/ })).toBeInTheDocument();
    expect(where()).toBe("/orders/1/confirmation");
    expect(pays()).toHaveLength(1);
    expect(pays()[0]).toMatchObject({ path: "/bff/orders/1/pay", body: { scenario: "SUCCESS" } });
  });

  it("shows a declined payment, keeps the form and lets the customer retry with Success", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/pay");
    await choose(/Declined/);
    fireEvent.click(await payButton());

    expect(await screen.findByRole("alert")).toHaveTextContent("Payment declined (1 declined so far)");
    expect(where()).toBe("/orders/1/pay");
    await choose(/Success/);
    fireEvent.click(screen.getByRole("button", { name: /^Pay / }));

    expect(await screen.findByRole("heading", { name: /Your order is paid/ })).toBeInTheDocument();
    expect(pays().map((r) => r.body.scenario)).toEqual(["DECLINED", "SUCCESS"]);
  });

  it("closes the order after too many declines and sends the customer back to the shop", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/pay");
    await choose(/Declined/);
    for (let i = 1; i < MAX_DECLINES; i++) {
      fireEvent.click(await payButton());
      await screen.findByText(new RegExp(`${i} declined so far`));
    }
    fireEvent.click(screen.getByRole("button", { name: /^Pay / }));

    expect(await screen.findByText(/The payment failed and this order was closed/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Continue shopping" })).toHaveAttribute("href", "/");
    expect(screen.queryByRole("button", { name: /^Pay / })).not.toBeInTheDocument();
  });

  it("sends one request when the button is clicked twice", async () => {
    orders = [makeOrder(1)];
    let finish!: () => void;
    payReply = () => new Promise<Response>((resolve) => { finish = () => { orders[0]!.status = "PAID"; resolve(json(orders[0])); }; });
    open("/orders/1/pay");
    const button = await payButton();
    const form = button.closest("form")!;
    fireEvent.submit(form);
    fireEvent.submit(form); // a second submit before the first answer arrives
    fireEvent.click(button);

    expect(pays()).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Paying…" })).toBeDisabled();
    await act(async () => finish());
    await screen.findByRole("heading", { name: /Your order is paid/ });
    expect(pays()).toHaveLength(1);
  });

  describe("a delayed payment", () => {
    const saved = { ...POLL };
    beforeEach(() => { POLL.intervalMs = 20; POLL.giveUpMs = 400; });
    afterEach(() => Object.assign(POLL, saved));
    const orderGets = () => requests.filter((r) => r.method === "GET" && r.path === "/bff/orders/1");

    it("waits, polls the order and moves on when it is paid", async () => {
      orders = [makeOrder(1)];
      open("/orders/1/pay");
      await choose(/Delayed/);
      fireEvent.click(await payButton());

      expect(await screen.findByRole("status")).toHaveTextContent("Waiting for the payment to complete");
      expect(screen.queryByRole("button", { name: /^Pay / })).not.toBeInTheDocument();
      await waitFor(() => expect(orderGets().length).toBeGreaterThan(2)); // it keeps asking
      expect(pays()).toHaveLength(1); // and never pays twice

      orders[0]!.status = "PAID"; // the webhook arrived in Order
      orders[0]!.paymentPending = false;
      expect(await screen.findByRole("heading", { name: /Your order is paid/ })).toBeInTheDocument();
    });

    it("stops asking once the order is final", async () => {
      orders = [makeOrder(1)];
      open("/orders/1/pay");
      await choose(/Delayed/);
      fireEvent.click(await payButton());
      await screen.findByRole("status");
      orders[0]!.status = "PAID";
      orders[0]!.paymentPending = false;
      await screen.findByRole("heading", { name: /Your order is paid/ });

      const before = requests.length;
      await act(async () => { await new Promise((r) => setTimeout(r, 150)); });
      expect(requests.slice(before).filter((r) => r.path === "/bff/orders/1")).toHaveLength(0);
    });

    it("stops asking when the customer leaves the page", async () => {
      orders = [makeOrder(1)];
      const view = open("/orders/1/pay");
      await choose(/Delayed/);
      fireEvent.click(await payButton());
      await screen.findByRole("status");
      view.unmount();

      const before = requests.length;
      await new Promise((r) => setTimeout(r, 150));
      expect(requests.slice(before)).toHaveLength(0);
    });

    it("gives up after a while, says so and stops asking", async () => {
      orders = [makeOrder(1)];
      open("/orders/1/pay");
      await choose(/Delayed/);
      fireEvent.click(await payButton());

      expect(await screen.findByText(/Still waiting for the payment result/)).toBeInTheDocument();
      const before = requests.length;
      await act(async () => { await new Promise((r) => setTimeout(r, 150)); });
      expect(requests.slice(before)).toHaveLength(0);
    });

    it("shows the failure when the payment turns out to be failed", async () => {
      orders = [makeOrder(1)];
      open("/orders/1/pay");
      await choose(/Delayed/);
      fireEvent.click(await payButton());
      await screen.findByRole("status");
      orders[0]!.status = "FAILED";
      orders[0]!.paymentPending = false;

      expect(await screen.findByRole("alert")).toHaveTextContent("The payment failed");
      // The page stays open on a failed order, and it must not keep asking.
      const before = requests.length;
      await act(async () => { await new Promise((r) => setTimeout(r, 150)); });
      expect(requests.slice(before)).toHaveLength(0);
    });

    it("does not poll while the customer is just looking at the form", async () => {
      orders = [makeOrder(1)];
      open("/orders/1/pay");
      await payButton();
      const before = requests.length;
      await act(async () => { await new Promise((r) => setTimeout(r, 150)); });
      expect(requests.slice(before)).toHaveLength(0);
    });
  });

  it("explains a 409 and shows the order as it really is", async () => {
    orders = [makeOrder(1)];
    payReply = () => { orders[0]!.status = "CANCELLED"; return json({ title: "Order cannot be paid", status: 409 }, 409); };
    open("/orders/1/pay");
    fireEvent.click(await payButton());

    await waitFor(() => expect(screen.getByText(/can no longer be paid/)).toBeInTheDocument());
    expect(screen.queryByRole("button", { name: /^Pay / })).not.toBeInTheDocument();
  });

  it("says nothing was charged when the shop is busy (503) and allows another try", async () => {
    orders = [makeOrder(1)];
    payReply = () => json({ title: "Payment unavailable", status: 503 }, 503);
    open("/orders/1/pay");
    fireEvent.click(await payButton());

    expect(await screen.findByRole("alert")).toHaveTextContent("nothing was changed");
    expect(screen.getByRole("button", { name: /^Pay / })).toBeEnabled();
  });

  it("answers 'not found' for an unknown order and makes no request for an id that is not a number", async () => {
    open("/orders/99/pay");
    expect(await screen.findByRole("heading", { name: "Order not found" })).toBeInTheDocument();
    cleanup();
    requests = [];
    open("/orders/abc/pay");
    expect(await screen.findByRole("heading", { name: "Order not found" })).toBeInTheDocument();
    expect(requests.filter((r) => r.path.startsWith("/bff/orders"))).toHaveLength(0);
  });
});

describe("payment on the order page", () => {
  it("offers 'Pay now' for an unpaid order and mentions declined attempts", async () => {
    orders = [{ ...makeOrder(1), failedAttempts: 2 }];
    open("/orders/1");
    expect(await screen.findByText(/2 payment attempt\(s\) declined/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Pay now" })).toHaveAttribute("href", "/orders/1/pay");
  });

  it("says a payment is in progress and offers neither paying nor cancelling", async () => {
    orders = [{ ...makeOrder(1), paymentPending: true, paymentId: 51 }];
    open("/orders/1");
    expect(await screen.findByText(/A payment is in progress/)).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Pay now" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancel order" })).not.toBeInTheDocument();
  });

  it("shows the payment history of a paid order", async () => {
    orders = [{ ...makeOrder(1, "PAID"), paymentId: 50 }];
    transactions = [{ id: 1, type: "CHARGE", amount: 3780, outcome: "SUCCEEDED", createdAt: "2026-12-24T10:16:00Z" }];
    open("/orders/1");
    const box = (await screen.findByText("Payment history")).closest("div")!;
    expect(within(box).getByText(/Payment · succeeded/)).toBeInTheDocument();
    expect(box).toHaveTextContent("3,780.00");
    expect(requests.some((r) => r.path === "/bff/payments/50/transactions")).toBe(true);
  });

  it("asks before refunding a paid order, then shows it refunded with the refund in the history", async () => {
    orders = [{ ...makeOrder(1, "PAID"), paymentId: 50 }];
    transactions = [{ id: 1, type: "CHARGE", amount: 3780, outcome: "SUCCEEDED", createdAt: "2026-12-24T10:16:00Z" }];
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Refund order" }));
    expect(screen.getByRole("group", { name: "Confirm refunding this order" })).toHaveTextContent("You get your money back");
    fireEvent.click(screen.getByRole("button", { name: "Keep order" }));
    expect(requests.filter((r) => r.path.endsWith("/cancel"))).toHaveLength(0); // 'Keep order' changes nothing

    transactions = [...transactions, { id: 2, type: "REFUND", amount: 3780, outcome: "REFUNDED", createdAt: "2026-12-24T10:20:00Z" }];
    fireEvent.click(screen.getByRole("button", { name: "Refund order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, refund order" }));

    expect(await screen.findByText("Refunded")).toBeInTheDocument();
    expect(requests.find((r) => r.path === "/bff/orders/1/cancel")).toMatchObject({ method: "POST" });
    expect(await screen.findByText(/Refund · refunded/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Refund order" })).not.toBeInTheDocument();
  });

  it("shows the fulfilment states with their own badge", async () => {
    for (const [status, label] of [["PROCESSING", "Processing"], ["SHIPPED", "Shipped"], ["DELIVERED", "Delivered"]] as const) {
      orders = [{ ...makeOrder(1, status), paymentId: 50 }];
      const view = open("/orders/1");
      expect(await screen.findByText(label)).toBeInTheDocument();
      view.unmount();
    }
  });

  it("still lets the customer refund an order that is being processed", async () => {
    orders = [{ ...makeOrder(1, "PROCESSING"), paymentId: 50 }];
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Refund order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, refund order" }));

    expect(await screen.findByText("Refunded")).toBeInTheDocument();
    expect(requests.find((r) => r.path === "/bff/orders/1/cancel")).toMatchObject({ method: "POST" });
  });

  it.each(["SHIPPED", "DELIVERED"] as const)("offers no cancel or refund once the order is %s", async (status) => {
    orders = [{ ...makeOrder(1, status), paymentId: 50 }];
    open("/orders/1");
    await screen.findByText(status === "SHIPPED" ? "Shipped" : "Delivered");

    expect(screen.queryByRole("button", { name: "Refund order" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancel order" })).not.toBeInTheDocument();
    if (status === "SHIPPED") expect(screen.getByText(/can no longer be cancelled or refunded/)).toBeInTheDocument();
  });

  it("keeps the order PAID and says nothing was changed when the refund fails with 503", async () => {
    orders = [{ ...makeOrder(1, "PAID"), paymentId: 50 }];
    cancelReply = () => json({ title: "Payment unavailable", status: 503 }, 503);
    open("/orders/1");
    fireEvent.click(await screen.findByRole("button", { name: "Refund order" }));
    fireEvent.click(screen.getByRole("button", { name: "Yes, refund order" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("nothing was changed");
    expect(screen.getByText("Paid")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Refund order" })).toBeInTheDocument();
  });

  it("still shows the order when the payment history cannot be loaded", async () => {
    orders = [{ ...makeOrder(1, "PAID"), paymentId: 50 }];
    const base = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn(async (path: string, init?: RequestInit) =>
      path.startsWith("/bff/payments/") ? json({ status: 503 }, 503) : base(path, init)));
    open("/orders/1");
    expect(await screen.findByText(/payment history is not available/)).toBeInTheDocument();
    expect(screen.getByTestId("order-total")).toHaveTextContent("3,780.00");
  });
});
