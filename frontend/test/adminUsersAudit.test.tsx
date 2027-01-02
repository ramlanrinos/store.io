import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

const ME = "a1b2c3d4-0000-4000-8000-000000000000";
const ANA = "11111111-1111-4111-8111-111111111111";
const BOB = "22222222-2222-4222-8222-222222222222";
const OTHER_ADMIN = "33333333-3333-4333-8333-333333333333";

type Role = "CUSTOMER" | "ADMIN";
type Status = "ACTIVE" | "LOCKED";
const user = (id: string, email: string, role: Role, status: Status) => ({ id, email, role, status, createdAt: "2027-01-02T10:00:00Z" });
const ALL_USERS = [
  user(ME, "me@x.com", "ADMIN", "ACTIVE"),
  user(OTHER_ADMIN, "boss@x.com", "ADMIN", "ACTIVE"),
  user(ANA, "ana@x.com", "CUSTOMER", "ACTIVE"),
  user(BOB, "bob@x.com", "CUSTOMER", "LOCKED"),
];
const usersPage = (items: unknown[], overrides: object = {}) => ({ items, page: 0, size: 20, totalItems: items.length, totalPages: 1, ...overrides });

type Svc = "auth" | "order" | "catalog";
const entry = (service: Svc, id: number, action: string, extra: object = {}) => ({
  service, id, actorId: ME, action, targetType: "USER", targetId: ANA, details: null, createdAt: "2027-01-02T10:00:00Z", ...extra,
});
const auditPage = (items: unknown[], overrides: object = {}) => ({
  items, page: 0, size: 20, services: { auth: "OK", order: "OK", catalog: "OK" }, ...overrides,
});

interface Call { path: string; method: string; body?: unknown }
let calls: Call[];
let session: { id: string; role: "CUSTOMER" | "ADMIN" } | null;
let usersReply: (url: URL) => Response;
let actionReply: (id: string, action: string) => Response;
let auditReply: (url: URL) => Response;

beforeEach(() => {
  calls = [];
  session = { id: ME, role: "ADMIN" };
  usersReply = () => json(usersPage(ALL_USERS));
  actionReply = (id, action) => json(user(id, "x@x.com", "CUSTOMER", action === "lock" ? "LOCKED" : "ACTIVE"));
  auditReply = () => json(auditPage([
    entry("order", 9, "ORDER_REFUNDED", { targetType: "ORDER", targetId: "5", details: "refunded 100.00", createdAt: "2027-01-02T11:00:00Z" }),
    entry("auth", 2, "USER_LOCKED"),
  ]));
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    calls.push({ path, method: init.method ?? "GET", body: init.body ? JSON.parse(init.body as string) : undefined });
    const url = new URL(path, "http://localhost");
    if (url.pathname === "/bff/auth/me") return session ? json(session) : json({ status: 401 }, 401);
    if (url.pathname === "/bff/admin/users") return usersReply(url);
    const act = /^\/bff\/admin\/users\/([^/]+)\/(lock|unlock)$/.exec(url.pathname);
    if (act) return actionReply(act[1]!, act[2]!);
    if (url.pathname === "/bff/admin/audit") return auditReply(url);
    if (url.pathname === "/bff/catalog/categories") return json([]);
    if (url.pathname === "/bff/catalog/products") return json({ content: [], page: 0, size: 12, totalElements: 0, totalPages: 0 });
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
const getCalls = (prefix: string) => calls.filter((c) => c.method === "GET" && c.path.startsWith(prefix)).map((c) => new URL(c.path, "http://localhost").searchParams);
const posts = () => calls.filter((c) => c.method === "POST");
const pageButtons = () => within(screen.getByRole("main")).queryAllByRole("button").map((b) => b.textContent);

describe("access", () => {
  it("sends a visitor to /login and a customer to the storefront, and calls no admin API", async () => {
    session = null;
    const a = open("/admin/users");
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
    a.unmount();
    session = { id: "c1", role: "CUSTOMER" };
    open("/admin/audit");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith("/bff/admin/"))).toBe(false);
  });
});

describe("users page", () => {
  it("lists email, role, status and registration date", async () => {
    open("/admin/users");
    await screen.findByText("ana@x.com");
    const rows = screen.getAllByRole("row").slice(1).map((r) => r.textContent!);
    expect(rows[2]).toContain("ana@x.com");
    expect(rows[2]).toContain("Customer");
    expect(rows[2]).toContain("Active");
    expect(rows[3]).toContain("Locked");
    expect(rows[0]).toContain("Admin");
    expect(screen.getByText("4 users · page 1 of 1")).toBeInTheDocument();
    expect(getCalls("/bff/admin/users?")[0]!.toString()).toBe("page=0&size=20");
  });

  it("sends the role and status filters and resets the page, and reads them from the URL", async () => {
    open("/admin/users?page=2");
    await screen.findByText("ana@x.com");
    fireEvent.change(screen.getByLabelText("Status"), { target: { value: "LOCKED" } });
    await waitFor(() => expect(where()).toBe("/admin/users?status=LOCKED"));
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "CUSTOMER" } });
    await waitFor(() => expect(where()).toBe("/admin/users?status=LOCKED&role=CUSTOMER"));
    await waitFor(() => expect(Object.fromEntries(getCalls("/bff/admin/users?").at(-1)!)).toEqual({ status: "LOCKED", role: "CUSTOMER", page: "0", size: "20" }));
  });

  it("pages forward and back", async () => {
    usersReply = (url) => json(usersPage([ALL_USERS[2]], { page: Number(url.searchParams.get("page")), totalPages: 3, totalItems: 41 }));
    open("/admin/users");
    expect(await screen.findByText("Page 1 of 3")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Page 2 of 3")).toBeInTheDocument();
    expect(where()).toBe("/admin/users?page=1");
    fireEvent.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("Page 1 of 3")).toBeInTheDocument();
  });

  it("offers Lock only on an active customer, and Unlock on a locked account", async () => {
    open("/admin/users");
    await screen.findByText("ana@x.com");
    // my own row (me@x.com) and the other admin (boss@x.com) have no button at all
    expect(pageButtons()).toEqual(["Lock ana@x.com", "Unlock bob@x.com", "Previous", "Next"]);
  });

  it("offers no Lock on an admin row or on my own row, whatever the data says", async () => {
    usersReply = () => json(usersPage([user(ME, "me@x.com", "ADMIN", "ACTIVE"), user(OTHER_ADMIN, "boss@x.com", "ADMIN", "ACTIVE")]));
    open("/admin/users");
    await screen.findByText("boss@x.com");
    expect(pageButtons().filter((b) => b!.startsWith("Lock"))).toEqual([]);
  });

  it("asks before locking, locks on yes and reloads the list", async () => {
    let locked = false;
    usersReply = () => json(usersPage([user(ANA, "ana@x.com", "CUSTOMER", locked ? "LOCKED" : "ACTIVE")]));
    actionReply = () => { locked = true; return json(user(ANA, "ana@x.com", "CUSTOMER", "LOCKED")); };
    open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Lock ana@x.com" }));
    const group = screen.getByRole("group", { name: "Confirm lock ana@x.com" });
    expect(group).toHaveTextContent("They can no longer log in");
    expect(posts()).toHaveLength(0);
    fireEvent.click(within(group).getByRole("button", { name: "Yes, lock" }));
    expect(await screen.findByRole("status")).toHaveTextContent("ana@x.com is now locked.");
    expect(posts()).toEqual([{ path: `/bff/admin/users/${ANA}/lock`, method: "POST", body: {} }]);
    expect(await screen.findByRole("button", { name: "Unlock ana@x.com" })).toBeInTheDocument();
  });

  it("sends nothing when the confirmation is cancelled", async () => {
    open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Lock ana@x.com" }));
    fireEvent.click(within(screen.getByRole("group")).getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("group")).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("asks before unlocking and unlocks on yes", async () => {
    open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Unlock bob@x.com" }));
    const group = screen.getByRole("group", { name: "Confirm unlock bob@x.com" });
    expect(posts()).toHaveLength(0);
    fireEvent.click(within(group).getByRole("button", { name: "Yes, unlock" }));
    expect(await screen.findByRole("status")).toHaveTextContent("bob@x.com is now active.");
    expect(posts()).toEqual([{ path: `/bff/admin/users/${BOB}/unlock`, method: "POST", body: {} }]);
  });

  it("shows Auth's own message on a 409 and loads the list again", async () => {
    actionReply = () => json({ title: "Lock not allowed", status: 409, detail: "An admin cannot lock another admin" }, 409);
    open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Lock ana@x.com" }));
    fireEvent.click(within(screen.getByRole("group")).getByRole("button", { name: "Yes, lock" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("An admin cannot lock another admin");
    await waitFor(() => expect(getCalls("/bff/admin/users?")).toHaveLength(2));
    expect(screen.queryByRole("group")).not.toBeInTheDocument();
  });

  it("shows messages for 404 and for an ended session", async () => {
    actionReply = () => json({ status: 404 }, 404);
    const a = open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Lock ana@x.com" }));
    fireEvent.click(within(screen.getByRole("group")).getByRole("button", { name: "Yes, lock" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("This account was not found.");
    a.unmount();
    actionReply = () => json({ status: 401 }, 401);
    open("/admin/users");
    fireEvent.click(await screen.findByRole("button", { name: "Lock ana@x.com" }));
    fireEvent.click(within(screen.getByRole("group")).getByRole("button", { name: "Yes, lock" }));
    expect(await screen.findByRole("link", { name: "Log in" })).toHaveAttribute("href", "/login");
  });

  it("has empty and error states, and the error can be retried", async () => {
    usersReply = () => json(usersPage([]));
    const a = open("/admin/users");
    expect(await screen.findByText("No users match.")).toBeInTheDocument();
    a.unmount();
    usersReply = () => json({ status: 502 }, 502);
    open("/admin/users");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
    usersReply = () => json(usersPage([ALL_USERS[2]]));
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("ana@x.com")).toBeInTheDocument();
  });

  it("shows Loading… first", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    vi.stubGlobal("fetch", vi.fn(async (path: string) => {
      const url = new URL(path, "http://localhost");
      if (url.pathname === "/bff/auth/me") return json(session);
      await gate;
      return json(usersPage([]));
    }));
    open("/admin/users");
    await screen.findByRole("heading", { name: "Users", level: 2 });
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    release();
    expect(await screen.findByText("No users match.")).toBeInTheDocument();
  });
});

describe("audit page", () => {
  it("lists time, service, actor, action, target and details, newest first as sent", async () => {
    open("/admin/audit");
    await screen.findByRole("table");
    const rows = screen.getAllByRole("row").slice(1).map((r) => r.textContent!);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toContain("Order");
    expect(rows[0]).toContain("a1b2c3d4");
    expect(rows[0]).toContain("order refunded");
    expect(rows[0]).toContain("ORDER 5");
    expect(rows[0]).toContain("refunded 100.00");
    expect(rows[1]).toContain("Auth");
    expect(rows[1]).toContain("user locked");
    expect(getCalls("/bff/admin/audit?")[0]!.toString()).toBe("page=0&size=20");
  });

  it("is read-only: no edit, delete or form control on the page", async () => {
    open("/admin/audit");
    await screen.findByRole("table");
    const labels = pageButtons();
    expect(labels.some((l) => /edit|delete|remove|restore/i.test(l ?? ""))).toBe(false);
    expect(within(screen.getByRole("main")).queryAllByRole("textbox")).toHaveLength(0);
    expect(labels).toEqual(["a1b2c3d4", "a1b2c3d4", "Previous", "Next"]);
  });

  it("sends the service and action filters, and offers only that service's actions", async () => {
    open("/admin/audit");
    await screen.findByRole("table");
    const actions = () => within(screen.getByLabelText("Action")).getAllByRole("option").map((o) => (o as HTMLOptionElement).value);
    expect(actions()).toHaveLength(1 + 2 + 4 + 4);
    fireEvent.change(screen.getByLabelText("Service"), { target: { value: "order" } });
    await waitFor(() => expect(where()).toBe("/admin/audit?service=order"));
    expect(actions()).toEqual(["", "ORDER_PROCESSED", "ORDER_SHIPPED", "ORDER_DELIVERED", "ORDER_REFUNDED"]);
    fireEvent.change(screen.getByLabelText("Action"), { target: { value: "ORDER_REFUNDED" } });
    await waitFor(() => expect(Object.fromEntries(getCalls("/bff/admin/audit?").at(-1)!)).toEqual({ service: "order", action: "ORDER_REFUNDED", page: "0", size: "20" }));
  });

  it("drops an action that the newly chosen service does not write", async () => {
    open("/admin/audit?service=order&action=ORDER_REFUNDED");
    await screen.findByRole("table");
    fireEvent.change(screen.getByLabelText("Service"), { target: { value: "auth" } });
    await waitFor(() => expect(where()).toBe("/admin/audit?service=auth"));
    fireEvent.change(screen.getByLabelText("Service"), { target: { value: "" } });
    await waitFor(() => expect(where()).toBe("/admin/audit"));
  });

  it("filters by actor when the actor is clicked, and clears it", async () => {
    open("/admin/audit");
    const [first] = await screen.findAllByRole("button", { name: "a1b2c3d4" });
    fireEvent.click(first!);
    await waitFor(() => expect(where()).toBe(`/admin/audit?actor=${ME}`));
    await waitFor(() => expect(getCalls("/bff/admin/audit?").at(-1)!.get("actor")).toBe(ME));
    fireEvent.click(await screen.findByRole("button", { name: "Clear actor" }));
    await waitFor(() => expect(where()).toBe("/admin/audit"));
  });

  it("names a log that is not available, and still shows the others", async () => {
    auditReply = () => json(auditPage([entry("auth", 2, "USER_LOCKED")], { services: { auth: "OK", order: "UNAVAILABLE", catalog: "UNAVAILABLE" } }));
    open("/admin/audit");
    expect(await screen.findByRole("status")).toHaveTextContent("The Order and Catalog log are not available right now");
    expect(within(screen.getByRole("table")).getByText("user locked")).toBeInTheDocument();
    expect(screen.getByRole("status")).not.toHaveTextContent("Auth");
  });

  it("shows no notice when every log answered or was skipped", async () => {
    auditReply = () => json(auditPage([entry("order", 1, "ORDER_SHIPPED")], { services: { auth: "SKIPPED", order: "OK", catalog: "SKIPPED" } }));
    open("/admin/audit?service=order");
    await screen.findByRole("table");
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });

  it("pages only inside the newest-100 window", async () => {
    const full = (page: number) => auditPage(Array.from({ length: 20 }, (_, i) => entry("auth", page * 100 + i, "USER_LOCKED")), { page });
    auditReply = (url) => json(full(Number(url.searchParams.get("page"))));
    open("/admin/audit?page=3");
    expect(await screen.findByText("Page 4")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Page 5")).toBeInTheDocument();
    expect(where()).toBe("/admin/audit?page=4");
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled(); // pages 0-4 x 20 = the newest 100
    fireEvent.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("Page 4")).toBeInTheDocument();
  });

  it("turns Next off on a short page", async () => {
    open("/admin/audit");
    await screen.findByRole("table");
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
  });

  it("has empty and error states, and the error can be retried", async () => {
    auditReply = () => json(auditPage([]));
    const a = open("/admin/audit");
    expect(await screen.findByText("No audit entries match.")).toBeInTheDocument();
    a.unmount();
    auditReply = () => json({ title: "Bad Gateway", status: 502 }, 502);
    open("/admin/audit");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
    auditReply = () => json(auditPage([entry("auth", 2, "USER_LOCKED")]));
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(within(await screen.findByRole("table")).getByText("user locked")).toBeInTheDocument();
  });

  it("shows Loading… first", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    vi.stubGlobal("fetch", vi.fn(async (path: string) => {
      const url = new URL(path, "http://localhost");
      if (url.pathname === "/bff/auth/me") return json(session);
      await gate;
      return json(auditPage([]));
    }));
    open("/admin/audit");
    await screen.findByRole("heading", { name: "Audit log", level: 2 });
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    release();
    expect(await screen.findByText("No audit entries match.")).toBeInTheDocument();
  });
});
