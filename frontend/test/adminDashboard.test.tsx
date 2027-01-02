import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

// Numbers chosen so that no sum or difference of them matches another: anything the browser calculated would show.
const orders = {
  period: "ALL",
  totalOrders: 37,
  ordersByStatus: { PENDING: 1, PENDING_PAYMENT: 2, PAID: 3, PROCESSING: 4, SHIPPED: 5, DELIVERED: 6, FAILED: 7, CANCELLED: 8, REFUNDED: 9 },
  revenue: { currency: "LKR", gross: 123456.5, refunded: 1000.25, net: 120001.75 },
};
const customers = { total: 41, active: 30, locked: 11, registeredLast7Days: 6 };
const dashboardOk = { orders: { status: "OK", data: orders }, customers: { status: "OK", data: customers }, lowStock: { status: "OK", data: { count: 2 } } };

const lowProduct = (id: number, name: string, stock: number) => ({
  id, categoryId: 1, categoryName: "Electronics", name, description: "d", price: 100, stockQuantity: stock, imageUrl: null, active: true,
});
const lowPage = (content: unknown[], overrides: object = {}) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1, ...overrides });

interface Call { path: string; method: string }
let calls: Call[];
let session: { id: string; role: "CUSTOMER" | "ADMIN" } | null;
let dashboardReply: (url: URL) => Response | Promise<Response>;
let lowStockReply: (url: URL) => Response;

beforeEach(() => {
  calls = [];
  session = { id: "a1b2c3d4-0000-4000-8000-000000000000", role: "ADMIN" };
  dashboardReply = () => json(dashboardOk);
  lowStockReply = () => json(lowPage([lowProduct(7, "Desk Lamp", 2), lowProduct(9, "Mug", 0)]));
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    calls.push({ path, method: init.method ?? "GET" });
    const url = new URL(path, "http://localhost");
    if (url.pathname === "/bff/auth/me") return session ? json(session) : json({ status: 401 }, 401);
    if (url.pathname === "/bff/admin/dashboard") return dashboardReply(url);
    if (url.pathname === "/bff/admin/low-stock") return lowStockReply(url);
    if (url.pathname === "/bff/catalog/categories") return json([]);
    if (url.pathname === "/bff/catalog/products") return json({ content: [], page: 0, size: 12, totalElements: 0, totalPages: 0 });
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
const card = (name: string) => screen.getByRole("region", { name });
const adminCalls = () => calls.filter((c) => c.path.startsWith("/bff/admin/"));

describe("admin layout", () => {
  it("shows the navigation and the admin's role and short id", async () => {
    open("/admin");
    const nav = await screen.findByRole("navigation", { name: "Admin" });
    const links = within(nav).getAllByRole("link").map((a) => [a.textContent, a.getAttribute("href")]);
    expect(links).toEqual([
      ["Dashboard", "/admin"],
      ["Orders", "/admin/orders"],
      ["Users", "/admin/users"],
      ["Products", "/admin/products"],
      ["Audit log", "/admin/audit"],
    ]);
    expect(screen.getByText("a1b2c3d4")).toBeInTheDocument();
    expect(screen.queryByText(/a1b2c3d4-0000/)).not.toBeInTheDocument();
  });

  it("marks the current page and navigates between admin pages inside the same layout", async () => {
    open("/admin");
    const nav = await screen.findByRole("navigation", { name: "Admin" });
    expect(within(nav).getByRole("link", { name: "Dashboard" })).toHaveAttribute("aria-current", "page");
    fireEvent.click(within(nav).getByRole("link", { name: "Products" }));
    expect(await screen.findByRole("heading", { name: "Manage products" })).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Admin" })).toBeInTheDocument();
    expect(within(screen.getByRole("navigation", { name: "Admin" })).getByRole("link", { name: "Products" })).toHaveAttribute("aria-current", "page");
  });

  it.each([["orders", "Orders"], ["users", "Users"], ["audit", "Audit log"]])("gives /admin/%s a placeholder page", async (path, title) => {
    open(`/admin/${path}`);
    expect(await screen.findByRole("heading", { name: title, level: 2 })).toBeInTheDocument();
    expect(screen.getByText("This page is coming soon.")).toBeInTheDocument();
  });

  it("answers an unknown admin path with a message inside the layout", async () => {
    open("/admin/nope");
    expect(await screen.findByText("Page not found.")).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Admin" })).toBeInTheDocument();
  });
});

describe("access", () => {
  it("sends a visitor to /login and a customer to the storefront, and calls no admin API", async () => {
    session = null;
    const first = open("/admin");
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
    first.unmount();
    session = { id: "c1", role: "CUSTOMER" };
    open("/admin/low-stock");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
    expect(where()).toBe("/");
    expect(adminCalls()).toHaveLength(0);
  });
});

describe("dashboard", () => {
  it("shows every value exactly as the backend sent it", async () => {
    open("/admin");
    const ordersCard = await screen.findByRole("region", { name: "Orders" });
    expect(within(ordersCard).getByText("37 orders")).toBeInTheDocument();
    const counts: Record<string, string> = {
      Pending: "1", "Waiting for payment": "2", Paid: "3", Processing: "4", Shipped: "5", Delivered: "6", Failed: "7", Cancelled: "8", Refunded: "9",
    };
    for (const [label, n] of Object.entries(counts)) {
      expect(within(ordersCard.querySelector("ul")!).getByText(label).parentElement).toHaveTextContent(`${label}${n}`);
    }
    const money = (label: string) => within(card("Revenue")).getByText(label).parentElement!.textContent!.replace(/\s/g, " "); // Intl uses a no-break space
    expect(money("Gross")).toBe("GrossLKR 123,456.50");
    expect(money("Refunded")).toBe("RefundedLKR 1,000.25");
    // 123456.50 - 1000.25 would be 122,456.25: the page shows the backend's own net, not a calculation
    expect(money("Net")).toBe("NetLKR 120,001.75");
    const cust = (label: string) => within(card("Customers")).getByText(label).parentElement!.textContent;
    expect(cust("Total")).toBe("Total41");
    expect(cust("Active")).toBe("Active30");
    expect(cust("Locked")).toBe("Locked11");
    expect(cust("Registered in the last 7 days")).toBe("Registered in the last 7 days6");
    expect(within(card("Low stock")).getByText("2 products are running low.")).toBeInTheDocument();
    expect(within(card("Low stock")).getByRole("link", { name: "View low-stock products" })).toHaveAttribute("href", "/admin/low-stock");
  });

  it("shows the backend's net even when it is not gross minus refunded", async () => {
    dashboardReply = () => json({ ...dashboardOk, orders: { status: "OK", data: { ...orders, revenue: { currency: "LKR", gross: 500, refunded: 100, net: 777 } } } });
    open("/admin");
    await screen.findByRole("region", { name: "Revenue" });
    expect(within(card("Revenue")).getByText("Net").parentElement!.textContent!.replace(/\s/g, " ")).toBe("NetLKR 777.00");
  });

  it("asks for the whole period first and again when the period changes", async () => {
    open("/admin");
    await screen.findByRole("region", { name: "Orders" });
    fireEvent.change(screen.getByLabelText("Period"), { target: { value: "LAST_7_DAYS" } });
    await waitFor(() => expect(calls.filter((c) => c.path.startsWith("/bff/admin/dashboard"))).toHaveLength(2));
    expect(calls.filter((c) => c.path.startsWith("/bff/admin/dashboard")).map((c) => c.path)).toEqual([
      "/bff/admin/dashboard?period=ALL",
      "/bff/admin/dashboard?period=LAST_7_DAYS",
    ]);
  });

  it("says 'running low' in the singular too", async () => {
    dashboardReply = () => json({ ...dashboardOk, lowStock: { status: "OK", data: { count: 1 } } });
    open("/admin");
    expect(await screen.findByText("1 product is running low.")).toBeInTheDocument();
  });

  it.each([
    ["orders", ["Orders", "Revenue"], ["Customers", "Low stock"]],
    ["customers", ["Customers"], ["Orders", "Revenue", "Low stock"]],
    ["lowStock", ["Low stock"], ["Orders", "Revenue", "Customers"]],
  ])("shows a clear message for an unavailable %s part and still shows the others", async (part, down, up) => {
    dashboardReply = () => json({ ...dashboardOk, [part]: { status: "UNAVAILABLE" } });
    open("/admin");
    await screen.findByRole("heading", { name: "Dashboard" });
    await waitFor(() => expect(screen.getAllByRole("region").length).toBe(4));
    for (const name of down) {
      expect(within(card(name)).getByRole("status")).toHaveTextContent("This part is not available right now");
    }
    for (const name of up) {
      expect(within(card(name)).queryByRole("status")).not.toBeInTheDocument();
    }
    expect(within(card("Customers")).queryByText("Total")).toBe(part === "customers" ? null : within(card("Customers")).queryByText("Total"));
  });

  it("shows Loading… first", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    dashboardReply = async () => {
      await gate;
      return json(dashboardOk);
    };
    open("/admin");
    await screen.findByRole("heading", { name: "Dashboard" }); // the lazy chunk and the session are ready
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    release();
    expect(await screen.findByRole("region", { name: "Orders" })).toBeInTheDocument();
  });

  it("shows an error with Try again, and the retry loads the data", async () => {
    dashboardReply = () => json({ title: "Bad Gateway", status: 502 }, 502);
    open("/admin");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
    dashboardReply = () => json(dashboardOk);
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("region", { name: "Orders" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("offers a login link when the session has ended", async () => {
    dashboardReply = () => json({ title: "Unauthorized", status: 401 }, 401);
    open("/admin");
    expect(await screen.findByRole("link", { name: "Log in" })).toHaveAttribute("href", "/login");
  });
});

describe("low-stock page", () => {
  it("lists the products with their stock and a link to each edit page", async () => {
    open("/admin/low-stock");
    expect(await screen.findByRole("link", { name: "Edit Desk Lamp" })).toHaveAttribute("href", "/admin/products/7/edit");
    expect(screen.getByRole("link", { name: "Edit Mug" })).toHaveAttribute("href", "/admin/products/9/edit");
    const rows = screen.getAllByRole("row").slice(1).map((r) => r.textContent);
    expect(rows[0]).toContain("Desk Lamp");
    expect(rows[0]).toContain("Electronics");
    expect(rows[0]).toMatch(/2Edit/);
    expect(rows[1]).toMatch(/0Edit/);
    expect(calls.find((c) => c.path.startsWith("/bff/admin/low-stock"))!.path).toBe("/bff/admin/low-stock?threshold=5&page=0&size=20");
  });

  it("shows an empty message, an error with Try again, and pages", async () => {
    lowStockReply = () => json(lowPage([]));
    const a = open("/admin/low-stock");
    expect(await screen.findByText("No product is running low.")).toBeInTheDocument();
    a.unmount();

    let fail = true;
    lowStockReply = () => (fail ? json({ status: 500 }, 500) : json(lowPage([lowProduct(7, "Desk Lamp", 2)])));
    const b = open("/admin/low-stock");
    expect(await screen.findByRole("alert")).toBeInTheDocument();
    fail = false;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("link", { name: "Edit Desk Lamp" })).toBeInTheDocument();
    b.unmount();

    lowStockReply = (url) => json(lowPage([lowProduct(7, "Desk Lamp", 2)], { page: Number(url.searchParams.get("page")), totalPages: 2, totalElements: 21 }));
    open("/admin/low-stock");
    expect(await screen.findByText("Page 1 of 2")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Page 2 of 2")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();
  });
});
