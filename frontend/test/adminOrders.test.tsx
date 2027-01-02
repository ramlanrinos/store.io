import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

const CUSTOMER = "7b1d3c4e-5f60-4a71-8b92-0c1d2e3f4a5b";
const STATUSES = ["PENDING", "PENDING_PAYMENT", "PAID", "PROCESSING", "SHIPPED", "DELIVERED", "FAILED", "CANCELLED", "REFUNDED"] as const;
type Status = (typeof STATUSES)[number];

const orderOf = (id: number, status: Status, extra: object = {}) => ({
  id, status, total: 9001.5,
  shipping: { name: "Nimal Perera", line1: "12 Lake Rd", line2: null, city: "Kandy", phone: "0771234567" },
  items: [{ productId: 7, name: "Desk Lamp", unitPrice: 4500.25, quantity: 2, lineTotal: 9000.5 }],
  failedAttempts: 0, paymentPending: false, paymentId: 55, createdAt: "2027-01-02T10:00:00Z", ...extra,
});
const adminOrder = (id: number, status: Status, refundInProgress = false, extra: object = {}) => ({
  customerId: CUSTOMER, refundInProgress, order: orderOf(id, status, extra),
});
const row = (id: number, status: Status, total = 9001.5) => ({ id, customerId: CUSTOMER, status, total, createdAt: "2027-01-02T10:00:00Z" });
const page = (content: unknown[], overrides: object = {}) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1, ...overrides });

interface Call { path: string; method: string; body?: unknown }
let calls: Call[];
let session: { id: string; role: "CUSTOMER" | "ADMIN" } | null;
let listReply: (url: URL) => Response;
let detailReply: (id: string) => Response;
let actionReply: (id: string, action: string) => Response;

beforeEach(() => {
  calls = [];
  session = { id: "a1b2c3d4-0000-4000-8000-000000000000", role: "ADMIN" };
  listReply = () => json(page([row(5, "PAID"), row(4, "SHIPPED", 120)]));
  detailReply = (id) => json(adminOrder(Number(id), "PAID"));
  actionReply = (id) => json(adminOrder(Number(id), "PROCESSING"));
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    calls.push({ path, method: init.method ?? "GET", body: init.body ? JSON.parse(init.body as string) : undefined });
    const url = new URL(path, "http://localhost");
    if (url.pathname === "/bff/auth/me") return session ? json(session) : json({ status: 401 }, 401);
    if (url.pathname === "/bff/admin/orders") return listReply(url);
    const one = /^\/bff\/admin\/orders\/(\d+)(?:\/(\w+))?$/.exec(url.pathname);
    if (one && !one[2]) return detailReply(one[1]!);
    if (one && one[2]) return actionReply(one[1]!, one[2]);
    if (url.pathname === "/bff/catalog/categories") return json([]);
    if (url.pathname === "/bff/catalog/products") return json(page([]));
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
const listCalls = () => calls.filter((c) => c.method === "GET" && c.path.startsWith("/bff/admin/orders?")).map((c) => new URL(c.path, "http://localhost").searchParams);
const posts = () => calls.filter((c) => c.method === "POST");
const pageButtons = () => within(screen.getByRole("main")).queryAllByRole("button").map((b) => b.textContent); // not the header
const money = (t: string | null) => t!.replace(/\s/g, " "); // Intl uses a no-break space

describe("access", () => {
  it("sends a visitor to /login and a customer to the storefront, and calls no admin API", async () => {
    session = null;
    const first = open("/admin/orders");
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
    first.unmount();
    session = { id: "c1", role: "CUSTOMER" };
    open("/admin/orders/5");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith("/bff/admin/"))).toBe(false);
  });
});

describe("order list", () => {
  it("shows each order with status, total, date and customer, and links to the detail", async () => {
    open("/admin/orders");
    const link = await screen.findByRole("link", { name: "Order #5" });
    expect(link).toHaveAttribute("href", "/admin/orders/5");
    const rows = screen.getAllByRole("row").slice(1);
    expect(rows).toHaveLength(2);
    expect(money(rows[0]!.textContent)).toContain("Paid");
    expect(money(rows[0]!.textContent)).toContain("LKR 9,001.50");
    expect(rows[0]!.textContent).toContain("7b1d3c4e");
    expect(money(rows[1]!.textContent)).toContain("LKR 120.00");
    expect(screen.getByText("2 orders · page 1 of 1")).toBeInTheDocument();
    expect(listCalls()[0]!.toString()).toBe("page=0&size=20");
  });

  it("sends the status filter and resets the page", async () => {
    open("/admin/orders?page=2");
    await screen.findByRole("link", { name: "Order #5" });
    fireEvent.change(screen.getByLabelText("Status"), { target: { value: "SHIPPED" } });
    await waitFor(() => expect(where()).toBe("/admin/orders?status=SHIPPED"));
    await waitFor(() => expect(listCalls().at(-1)!.get("status")).toBe("SHIPPED"));
    expect(listCalls().at(-1)!.get("page")).toBe("0");
  });

  it("offers every status in the filter", async () => {
    open("/admin/orders");
    await screen.findByRole("link", { name: "Order #5" });
    const options = within(screen.getByLabelText("Status")).getAllByRole("option").map((o) => (o as HTMLOptionElement).value);
    expect(options).toEqual(["", ...STATUSES]);
  });

  it("filters by customer id, and refuses something that is not an id without a request", async () => {
    open("/admin/orders");
    await screen.findByRole("link", { name: "Order #5" });
    const before = calls.length;
    fireEvent.change(screen.getByLabelText("Customer id"), { target: { value: "not-an-id" } });
    fireEvent.click(screen.getByRole("button", { name: "Filter" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("A customer id looks like");
    expect(calls).toHaveLength(before);

    fireEvent.change(screen.getByLabelText("Customer id"), { target: { value: ` ${CUSTOMER} ` } });
    fireEvent.click(screen.getByRole("button", { name: "Filter" }));
    await waitFor(() => expect(where()).toBe(`/admin/orders?customerId=${CUSTOMER}`));
    await waitFor(() => expect(listCalls().at(-1)!.get("customerId")).toBe(CUSTOMER));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("reads the filters and the page from the URL", async () => {
    open(`/admin/orders?status=PAID&customerId=${CUSTOMER}&page=3`);
    await screen.findByRole("link", { name: "Order #5" });
    expect(Object.fromEntries(listCalls()[0]!)).toEqual({ status: "PAID", customerId: CUSTOMER, page: "3", size: "20" });
    expect(screen.getByLabelText("Status")).toHaveValue("PAID");
    expect(screen.getByLabelText("Customer id")).toHaveValue(CUSTOMER);
  });

  it("pages forward and back", async () => {
    listReply = (url) => json(page([row(5, "PAID")], { page: Number(url.searchParams.get("page")), totalPages: 3, totalElements: 41 }));
    open("/admin/orders");
    expect(await screen.findByText("Page 1 of 3")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Page 2 of 3")).toBeInTheDocument();
    expect(where()).toBe("/admin/orders?page=1");
    fireEvent.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("Page 1 of 3")).toBeInTheDocument();
    expect(where()).toBe("/admin/orders");
  });

  it("has loading, empty and error states", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    listReply = () => { throw new Error("replaced below"); };
    vi.stubGlobal("fetch", vi.fn(async (path: string) => {
      const url = new URL(path, "http://localhost");
      if (url.pathname === "/bff/auth/me") return json(session);
      await gate;
      return json(page([]));
    }));
    open("/admin/orders");
    await screen.findByRole("heading", { name: "Orders", level: 2 });
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    release();
    expect(await screen.findByText("No orders match.")).toBeInTheDocument();
  });

  it("shows an error with Try again that recovers", async () => {
    listReply = () => json({ title: "Bad Gateway", status: 502 }, 502);
    open("/admin/orders");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
    listReply = () => json(page([row(5, "PAID")]));
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("link", { name: "Order #5" })).toBeInTheDocument();
  });
});

describe("order detail", () => {
  it("shows the order exactly as sent: status, lines, totals, address, customer and payment", async () => {
    open("/admin/orders/5");
    expect(await screen.findByRole("heading", { name: "Order #5" })).toBeInTheDocument();
    expect(screen.getByText("Paid")).toBeInTheDocument();
    expect(screen.getByText("Desk Lamp")).toBeInTheDocument();
    expect(money(screen.getByText(/× 2/).textContent)).toBe("LKR 4,500.25 × 2");
    expect(money(screen.getByText("LKR 9,000.50").textContent)).toBe("LKR 9,000.50");
    expect(money(screen.getByTestId("order-total").textContent)).toBe("LKR 9,001.50"); // not 2 x 4500.25
    expect(screen.getByText("12 Lake Rd")).toBeInTheDocument();
    expect(screen.getByText(CUSTOMER)).toBeInTheDocument();
    expect(screen.getByText(/Payment #55/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Show this customer's orders" })).toHaveAttribute("href", `/admin/orders?customerId=${CUSTOMER}`);
    expect(calls[calls.length - 1]!.path).toBe("/bff/admin/orders/5");
  });

  it("has loading and error states, a not-found page and no request for a bad id", async () => {
    detailReply = () => json({ title: "Not Found", status: 404 }, 404);
    const a = open("/admin/orders/5");
    expect(await screen.findByRole("alert")).toHaveTextContent("This order was not found.");
    expect(screen.getByRole("link", { name: "Back to orders" })).toHaveAttribute("href", "/admin/orders");
    a.unmount();

    detailReply = () => json({ status: 500 }, 500);
    const b = open("/admin/orders/6");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
    b.unmount();

    detailReply = () => json({ status: 401 }, 401);
    const c = open("/admin/orders/7");
    expect(await screen.findByRole("link", { name: "Log in" })).toHaveAttribute("href", "/login");
    c.unmount();

    calls.length = 0;
    open("/admin/orders/abc");
    expect(await screen.findByRole("alert")).toHaveTextContent("This order was not found.");
    expect(calls.some((c) => c.path.startsWith("/bff/admin/orders/"))).toBe(false);
  });

  it.each<[Status, string[]]>([
    ["PENDING", []],
    ["PENDING_PAYMENT", []],
    ["PAID", ["Start processing", "Refund order"]],
    ["PROCESSING", ["Mark as shipped", "Refund order"]],
    ["SHIPPED", ["Mark as delivered"]],
    ["DELIVERED", []],
    ["FAILED", []],
    ["CANCELLED", []],
    ["REFUNDED", []],
  ])("offers only the valid buttons for a %s order", async (status, expected) => {
    detailReply = (id) => json(adminOrder(Number(id), status));
    open("/admin/orders/5");
    await screen.findByRole("heading", { name: "Order #5" });
    expect(pageButtons()).toEqual(expected);
  });

  it("hides the move buttons while a refund is in progress and says so", async () => {
    detailReply = (id) => json(adminOrder(Number(id), "PAID", true));
    open("/admin/orders/5");
    expect(await screen.findByRole("status")).toHaveTextContent("A refund is in progress");
    expect(screen.queryByRole("button", { name: "Start processing" })).not.toBeInTheDocument();
  });

  it.each([
    ["PAID", "Start processing", "process", "PROCESSING"],
    ["PROCESSING", "Mark as shipped", "ship", "SHIPPED"],
    ["SHIPPED", "Mark as delivered", "deliver", "DELIVERED"],
  ] as const)("moves a %s order with '%s' and shows the order Order sent back", async (status, label, action, after) => {
    detailReply = (id) => json(adminOrder(Number(id), status));
    actionReply = (id) => json(adminOrder(Number(id), after, false, { total: 777.25 }));
    open("/admin/orders/5");
    fireEvent.click(await screen.findByRole("button", { name: label }));
    await waitFor(() => expect(money(screen.getByTestId("order-total").textContent)).toBe("LKR 777.25"));
    expect(posts()).toEqual([{ path: `/bff/admin/orders/5/${action}`, method: "POST", body: {} }]);
    expect(screen.queryByRole("button", { name: label })).not.toBeInTheDocument();
  });

  it("asks before refunding, refunds on yes and sends nothing on 'Keep order'", async () => {
    actionReply = (id) => json(adminOrder(Number(id), "REFUNDED"));
    open("/admin/orders/5");
    fireEvent.click(await screen.findByRole("button", { name: "Refund order" }));
    const group = screen.getByRole("group", { name: "Confirm refunding this order" });
    expect(posts()).toHaveLength(0);
    fireEvent.click(within(group).getByRole("button", { name: "Keep order" }));
    expect(screen.queryByRole("group")).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);

    fireEvent.click(screen.getByRole("button", { name: "Refund order" }));
    fireEvent.click(within(screen.getByRole("group")).getByRole("button", { name: "Yes, refund order" }));
    expect(await screen.findByText("Refunded")).toBeInTheDocument();
    expect(posts()).toEqual([{ path: "/bff/admin/orders/5/refund", method: "POST", body: {} }]);
    expect(pageButtons()).toEqual([]);
  });

  it("shows Order's message on a 409, loads the order again and offers the buttons that now apply", async () => {
    // Another admin already moved the order to PROCESSING; this page still shows it as PAID.
    let current: Status = "PAID";
    detailReply = (id) => json(adminOrder(Number(id), current));
    actionReply = () => {
      current = "PROCESSING";
      return json({ title: "Order cannot be moved", status: 409, detail: "The order is PROCESSING, not PAID" }, 409);
    };
    open("/admin/orders/5");
    fireEvent.click(await screen.findByRole("button", { name: "Start processing" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("The order is PROCESSING, not PAID");
    expect(await screen.findByRole("button", { name: "Mark as shipped" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Start processing" })).not.toBeInTheDocument();
    expect(calls.filter((c) => c.method === "GET" && c.path === "/bff/admin/orders/5")).toHaveLength(2);
  });

  it("shows a message for a 503 and for an ended session", async () => {
    actionReply = () => json({ title: "Payment unavailable", status: 503 }, 503);
    const a = open("/admin/orders/5");
    fireEvent.click(await screen.findByRole("button", { name: "Start processing" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Nothing was changed");
    a.unmount();

    actionReply = () => json({ status: 401 }, 401);
    open("/admin/orders/5");
    fireEvent.click(await screen.findByRole("button", { name: "Start processing" }));
    expect(await screen.findByRole("link", { name: "Log in" })).toHaveAttribute("href", "/login");
  });
});
