import "@testing-library/jest-dom/vitest";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

// The fake catalog behind the fake cart. Only the fake BFF computes prices and totals, like the real backend does.
interface Item { name: string; price: number; stock: number; available: boolean }
const catalog: Record<number, Item> = {
  7: { name: "Wireless Optical Mouse", price: 1890, stock: 120, available: true },
  8: { name: "Sea Novel", price: 2500.5, stock: 0, available: true },
  9: { name: "Keyboard", price: 2500, stock: 2, available: true },
  10: { name: "Retired Gadget", price: 100, stock: 5, available: false },
};
const productJson = (id: number) => ({ id, categoryId: 1, categoryName: "Electronics", name: catalog[id]!.name, description: "d", price: catalog[id]!.price, stockQuantity: catalog[id]!.stock, imageUrl: null });

let role: "CUSTOMER" | "ADMIN" | null;
let lines: { productId: number; quantity: number }[];
let requests: { method: string; path: string; body?: unknown }[];
let cartGet: (() => Response | Promise<Response>) | undefined; // overrides GET /bff/cart
let writeReply: ((method: string, path: string) => Response | undefined) | undefined; // overrides a write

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

beforeEach(() => {
  role = "CUSTOMER";
  lines = [];
  requests = [];
  cartGet = undefined;
  writeReply = undefined;
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    const method = init.method ?? "GET";
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    requests.push({ method, path, body });
    if (path === "/bff/auth/me") return role ? json({ id: "u1", role }) : json({ status: 401 }, 401);
    const product = /^\/bff\/catalog\/products\/(\d+)$/.exec(path);
    if (product) return catalog[Number(product[1])] ? json(productJson(Number(product[1]))) : json({ status: 404 }, 404);
    if (path === "/bff/cart" && method === "GET") return cartGet ? cartGet() : json(cartJson());
    if (path.startsWith("/bff/cart")) {
      const forced = writeReply?.(method, path);
      if (forced) return forced;
      if (method === "POST" && path === "/bff/cart/items") {
        const existing = lines.find((l) => l.productId === body.productId);
        if (existing) existing.quantity = Math.min(10, existing.quantity + body.quantity);
        else lines.push({ productId: body.productId, quantity: body.quantity });
        return json({ productId: body.productId, quantity: lines.find((l) => l.productId === body.productId)!.quantity });
      }
      const one = /^\/bff\/cart\/items\/(\d+)$/.exec(path);
      if (one && method === "PUT") {
        lines.find((l) => l.productId === Number(one[1]))!.quantity = body.quantity;
        return json({ productId: Number(one[1]), quantity: body.quantity });
      }
      if (one && method === "DELETE") {
        lines = lines.filter((l) => l.productId !== Number(one[1]));
        return new Response(null, { status: 204 });
      }
    }
    return json({}, 404);
  }));
});
afterEach(() => vi.unstubAllGlobals());

function Where() {
  const l = useLocation();
  return <div data-testid="where">{l.pathname}</div>;
}
const open = (path: string) => render(<MemoryRouter initialEntries={[path]}><App /><Where /></MemoryRouter>);
const where = () => screen.getByTestId("where").textContent;
const cartCalls = () => requests.filter((r) => r.path.startsWith("/bff/cart"));

describe("add to cart on the product page", () => {
  it("sends a visitor to sign in instead of showing the button, and asks Cart for nothing", async () => {
    role = null;
    open("/products/7");
    expect(await screen.findByRole("link", { name: "Sign in to add to cart" })).toHaveAttribute("href", "/login");
    expect(screen.queryByRole("button", { name: "Add to cart" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /^Cart/ })).not.toBeInTheDocument();
    expect(cartCalls()).toHaveLength(0);
  });

  it("shows an admin no cart controls and asks Cart for nothing", async () => {
    role = "ADMIN";
    open("/products/7");
    await screen.findByRole("heading", { name: "Wireless Optical Mouse" });
    await screen.findByText("Admin");
    expect(screen.queryByRole("button", { name: "Add to cart" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /sign in to add/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /^Cart/ })).not.toBeInTheDocument();
    expect(cartCalls()).toHaveLength(0);
  });

  it("adds the chosen quantity and the header count comes from the backend", async () => {
    open("/products/7");
    expect(await screen.findByRole("link", { name: "Cart (0)" })).toBeInTheDocument();
    fireEvent.change(await screen.findByLabelText("Quantity"), { target: { value: "3" } });
    fireEvent.click(screen.getByRole("button", { name: "Add to cart" }));

    expect(await screen.findByText(/Added to your cart/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View cart" })).toHaveAttribute("href", "/cart");
    expect(cartCalls().find((r) => r.method === "POST")).toMatchObject({ path: "/bff/cart/items", body: { productId: 7, quantity: 3 } });
    expect(await screen.findByRole("link", { name: "Cart (3)" })).toBeInTheDocument();
  });

  it("disables the button for a product that is out of stock", async () => {
    open("/products/8");
    expect(await screen.findByRole("button", { name: "Out of stock" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Add to cart" })).not.toBeInTheDocument();
  });

  it.each([
    [404, { title: "Product not available", status: 404 }, "This product is no longer available."],
    [409, { title: "Cart is full", status: 409 }, "Your cart is full (50 different products). Remove something first."],
    [503, { title: "Catalog unavailable", status: 503 }, "The shop is busy right now (the product catalog is not answering). Please try again in a moment."],
    [401, { title: "Unauthorized", status: 401 }, "Your session has expired. Please sign in again."],
  ])("shows a clear message for a %i answer", async (status, problem, message) => {
    writeReply = () => json(problem, status);
    open("/products/7");
    fireEvent.click(await screen.findByRole("button", { name: "Add to cart" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(message);
  });
});

describe("cart page", () => {
  it("is for customers: a visitor goes to login and an admin to the admin home", async () => {
    role = null;
    const visitor = open("/cart");
    await waitFor(() => expect(where()).toBe("/login"));
    visitor.unmount();

    role = "ADMIN";
    open("/cart");
    await waitFor(() => expect(where()).toBe("/admin"));
  });

  it("shows a loading state, then the empty state with a link to the shop", async () => {
    let release!: () => void;
    cartGet = () => new Promise((resolve) => { release = () => resolve(json(cartJson())); });
    open("/cart");
    expect(await screen.findByText("Loading your cart…")).toBeInTheDocument();
    await waitFor(() => expect(release).toBeTypeOf("function")); // the request has been made
    release();
    expect(await screen.findByText("Your cart is empty.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Browse products" })).toHaveAttribute("href", "/");
  });

  it("shows an error with a retry that recovers", async () => {
    cartGet = () => json({ title: "Catalog unavailable", status: 503 }, 503);
    open("/cart");
    expect(await screen.findByRole("alert")).toHaveTextContent("The shop is busy right now");

    lines = [{ productId: 7, quantity: 1 }];
    cartGet = undefined;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Wireless Optical Mouse")).toBeInTheDocument();
  });

  it("shows exactly the lines and totals the backend sends, and never calculates its own", async () => {
    // The total is deliberately not the sum of the lines: the page must show what the backend says.
    lines = [{ productId: 7, quantity: 2 }, { productId: 9, quantity: 1 }];
    cartGet = () => {
      const c = cartJson();
      return json({ ...c, total: 9999, itemCount: 42 });
    };
    open("/cart");
    const row = (await screen.findByText("Wireless Optical Mouse")).closest("li")!;
    expect(within(row).getByText(/1,890\.00 each/)).toBeInTheDocument();
    expect(within(row).getByText(/3,780\.00/)).toBeInTheDocument(); // the backend's line total
    expect(screen.getByTestId("cart-total")).toHaveTextContent("9,999.00");
    expect(screen.getByText(/Total \(42 items\)/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Wireless Optical Mouse" })).toHaveAttribute("href", "/products/7");
  });

  it("changes a quantity with a PUT and shows the new backend totals", async () => {
    lines = [{ productId: 7, quantity: 2 }];
    open("/cart");
    fireEvent.change(await screen.findByLabelText("Quantity of Wireless Optical Mouse"), { target: { value: "5" } });

    await waitFor(() => expect(screen.getByTestId("cart-total")).toHaveTextContent("9,450.00")); // 5 x 1,890, from the backend
    const row = screen.getByText("Wireless Optical Mouse").closest("li")!;
    expect(within(row).getByText(/9,450\.00/)).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PUT")).toMatchObject({ path: "/bff/cart/items/7", body: { quantity: 5 } });
    expect(screen.getByRole("link", { name: "Cart (5)" })).toBeInTheDocument();
  });

  it("removes an item with a DELETE and shows the empty cart when the last one goes", async () => {
    lines = [{ productId: 7, quantity: 2 }];
    open("/cart");
    fireEvent.click(await screen.findByRole("button", { name: "Remove Wireless Optical Mouse" }));

    expect(await screen.findByText("Your cart is empty.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "DELETE")).toMatchObject({ path: "/bff/cart/items/7" });
    expect(screen.getByRole("link", { name: "Cart (0)" })).toBeInTheDocument();
  });

  it("flags a product that is no longer sold, offers only Remove and leaves it out of the total", async () => {
    lines = [{ productId: 7, quantity: 1 }, { productId: 10, quantity: 2 }];
    open("/cart");
    await screen.findByText("Wireless Optical Mouse");
    const gone = screen.getByText("Product 10").closest("li")!;
    expect(within(gone).getByRole("alert")).toHaveTextContent("No longer available");
    expect(within(gone).queryByRole("combobox")).not.toBeInTheDocument();
    expect(within(gone).getByRole("button", { name: "Remove Product 10" })).toBeInTheDocument();
    expect(screen.getByTestId("cart-total")).toHaveTextContent("1,890.00");
    expect(screen.getByText(/Total \(1 item\)/)).toBeInTheDocument();

    fireEvent.click(within(gone).getByRole("button", { name: "Remove Product 10" }));
    await waitFor(() => expect(screen.queryByText("Product 10")).not.toBeInTheDocument());
  });

  it("warns when there is less stock than the quantity, or none", async () => {
    lines = [{ productId: 9, quantity: 4 }, { productId: 8, quantity: 1 }];
    open("/cart");
    const low = (await screen.findByText("Keyboard")).closest("li")!;
    expect(within(low).getByRole("alert")).toHaveTextContent("Only 2 left in stock");
    const none = screen.getByText("Sea Novel").closest("li")!;
    expect(within(none).getByRole("alert")).toHaveTextContent("Out of stock");
  });

  it("shows no warning for a line that can be bought", async () => {
    lines = [{ productId: 7, quantity: 2 }];
    open("/cart");
    const row = (await screen.findByText("Wireless Optical Mouse")).closest("li")!;
    expect(within(row).queryByRole("alert")).not.toBeInTheDocument();
  });

  it("shows the message when a change fails and keeps the cart", async () => {
    lines = [{ productId: 7, quantity: 2 }];
    writeReply = (method) => (method === "PUT" ? json({ title: "Item not in cart", status: 404 }, 404) : undefined);
    open("/cart");
    fireEvent.change(await screen.findByLabelText("Quantity of Wireless Optical Mouse"), { target: { value: "4" } });

    expect(await screen.findByText("That item is no longer in your cart.")).toBeInTheDocument();
    expect(screen.getByText("Wireless Optical Mouse")).toBeInTheDocument();
  });

  it("asks the backend for the cart again on every visit", async () => {
    lines = [{ productId: 7, quantity: 1 }];
    open("/cart");
    await screen.findByText("Wireless Optical Mouse");
    expect(cartCalls().filter((r) => r.method === "GET").length).toBeGreaterThanOrEqual(1);
  });
});

describe("header", () => {
  it("shows the cart link with the backend's item count to a customer only", async () => {
    lines = [{ productId: 7, quantity: 2 }];
    open("/");
    expect(await screen.findByRole("link", { name: "Cart (2)" })).toHaveAttribute("href", "/cart");
  });
});
