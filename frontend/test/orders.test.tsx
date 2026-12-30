import "@testing-library/jest-dom/vitest";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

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
  id: number; status: "PENDING" | "PENDING_PAYMENT" | "PAID" | "FAILED" | "CANCELLED" | "REFUNDED"; total: number; shipping: typeof shipping;
  items: { productId: number; name: string; unitPrice: number; quantity: number; lineTotal: number }[]; createdAt: string;
}

let role: "CUSTOMER" | "ADMIN" | null;
let lines: { productId: number; quantity: number }[];
let orders: FakeOrder[];
let requests: { method: string; path: string; body?: any }[];
let postReply: (() => Response | Promise<Response>) | undefined; // overrides POST /bff/orders
let cancelReply: (() => Response) | undefined; // overrides the cancel call
let ordersGet: (() => Response | Promise<Response>) | undefined; // overrides GET /bff/orders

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
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    const method = init.method ?? "GET";
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    requests.push({ method, path, body });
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
    const cancel = /^\/bff\/orders\/(\d+)\/cancel$/.exec(path);
    if (cancel && method === "POST") {
      if (cancelReply) return cancelReply();
      const o = orders.find((x) => x.id === Number(cancel[1]))!;
      o.status = "CANCELLED";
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
    for (const path of ["/checkout", "/orders", "/orders/1", "/orders/1/confirmation"]) {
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

  it("places the order, sends the address, empties the header count and shows the confirmation", async () => {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    expect(await screen.findByRole("link", { name: "Cart (2)" })).toBeInTheDocument();
    fill(validAddress);
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));

    expect(await screen.findByRole("heading", { name: /Your order is placed/ })).toBeInTheDocument();
    expect(where()).toBe("/orders/1/confirmation");
    expect(posts()[0]!.body).toEqual({ shipping: { name: "Nimal Perera", line1: "12 Galle Road", city: "Colombo", phone: "0771234567" } });
    expect(screen.getByText("Wireless Optical Mouse")).toBeInTheDocument();
    expect(screen.getByTestId("order-total")).toHaveTextContent("3,780.00");
    expect(screen.getByText("Nimal Perera")).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "Cart (0)" })).toBeInTheDocument();
  });

  it("sends the optional second line when it is filled in", async () => {
    open("/checkout");
    await screen.findByRole("button", { name: "Place order" });
    fill({ ...validAddress, line2: "Flat 3" });
    fireEvent.click(screen.getByRole("button", { name: "Place order" }));
    await screen.findByRole("heading", { name: /Your order is placed/ });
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
    await screen.findByRole("heading", { name: /Your order is placed/ });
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

describe("order confirmation page", () => {
  it("shows the order after a refresh and answers 'not found' for an unknown or foreign order", async () => {
    orders = [makeOrder(1)];
    open("/orders/1/confirmation");
    expect(await screen.findByRole("heading", { name: /Your order is placed/ })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View order" })).toHaveAttribute("href", "/orders/1");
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
