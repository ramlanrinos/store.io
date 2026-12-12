import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

const categories = [
  { id: 1, name: "Electronics", slug: "electronics" },
  { id: 3, name: "Home & Kitchen", slug: "home-kitchen" },
];
const lamp = { id: 7, categoryId: 1, categoryName: "Electronics", name: "Desk Lamp", description: "Bright.", price: 4500, stockQuantity: 12, imageUrl: null, active: true };
const kettle = { id: 8, categoryId: 3, categoryName: "Home & Kitchen", name: "Old Kettle", description: "Retired.", price: 1890.5, stockQuantity: 0, imageUrl: "https://example.com/k.png", active: false };

const page = (content: unknown[], overrides: object = {}) => ({
  content, page: 0, size: 20, totalElements: content.length, totalPages: 1, ...overrides,
});

interface Call { path: string; method: string; headers: Record<string, string>; body?: unknown }
let calls: Call[];
let session: { id: string; role: "CUSTOMER" | "ADMIN" } | null;
let listReply: (url: URL) => Response;
let writeReply: (call: Call) => Response;
let detailReply: (id: string) => Response;

beforeEach(() => {
  calls = [];
  session = { id: "a1", role: "ADMIN" };
  listReply = () => json(page([lamp, kettle]));
  writeReply = () => json(lamp);
  detailReply = (id) => (id === "7" ? json(lamp) : id === "8" ? json(kettle) : json({ status: 404 }, 404));
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    const call: Call = {
      path, method: init.method ?? "GET", headers: (init.headers ?? {}) as Record<string, string>,
      body: init.body ? JSON.parse(init.body as string) : undefined,
    };
    calls.push(call);
    const url = new URL(path, "http://localhost");
    if (url.pathname === "/bff/auth/me") return session ? json(session) : json({ status: 401 }, 401);
    if (url.pathname === "/bff/catalog/categories") return json(categories);
    if (url.pathname === "/bff/catalog/products") return json(page([]));
    if (url.pathname === "/bff/admin/products" && call.method === "GET") return listReply(url);
    if (url.pathname === "/bff/admin/products") return writeReply(call);
    const detail = /^\/bff\/admin\/products\/(\d+|[^/]+)$/.exec(url.pathname);
    if (detail && call.method === "GET") return detailReply(detail[1]!);
    if (url.pathname.startsWith("/bff/admin/products/")) return call.method === "DELETE" ? new Response(null, { status: 204 }) : writeReply(call);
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
const listCalls = () => calls.filter((c) => c.method === "GET" && c.path.startsWith("/bff/admin/products?")).map((c) => new URL(c.path, "http://localhost").searchParams);
const writes = () => calls.filter((c) => c.method !== "GET" && c.path.startsWith("/bff/admin/"));
const change = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole("button", { name }));

describe("access", () => {
  it("sends a visitor to /login and never calls the admin API", async () => {
    session = null;
    open("/admin/products");
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith("/bff/admin/"))).toBe(false);
  });

  it("sends a customer away from every admin page", async () => {
    session = { id: "c1", role: "CUSTOMER" };
    for (const path of ["/admin/products", "/admin/products/new", "/admin/products/7/edit"]) {
      const { unmount } = open(path);
      expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
      unmount();
    }
    expect(calls.some((c) => c.path.startsWith("/bff/admin/"))).toBe(false);
  });

  it("gives an admin a link to the admin area and to product management", async () => {
    open("/admin");
    expect(await screen.findByRole("link", { name: "Manage products" })).toHaveAttribute("href", "/admin/products");
    expect(screen.getByRole("link", { name: "Admin area" })).toHaveAttribute("href", "/admin");
  });
});

describe("product list", () => {
  it("shows active and inactive products with their status", async () => {
    open("/admin/products");
    const lampRow = (await screen.findByText("Desk Lamp")).closest("tr")!;
    expect(within(lampRow).getByText("Active")).toBeInTheDocument();
    expect(within(lampRow).getByText(/4,500\.00/)).toBeInTheDocument();
    expect(within(lampRow).getByText("12")).toBeInTheDocument();
    const kettleRow = screen.getByText("Old Kettle").closest("tr")!;
    expect(within(kettleRow).getByText("Inactive")).toBeInTheDocument();
    expect(within(kettleRow).getByRole("button", { name: "Restore Old Kettle" })).toBeInTheDocument();
    expect(within(kettleRow).queryByRole("button", { name: /Delete/ })).not.toBeInTheDocument();
  });

  it("asks the BFF for the first page of 20, newest first", async () => {
    open("/admin/products");
    await screen.findByText("Desk Lamp");
    expect(Object.fromEntries(listCalls().at(-1)!)).toEqual({ sort: "createdAt,desc", page: "0", size: "20" });
  });

  it("search, category and status filters are sent to the BFF", async () => {
    open("/admin/products");
    await screen.findByText("Desk Lamp");
    change("Search", " lamp ");
    click("Search");
    await waitFor(() => expect(listCalls().at(-1)!.get("q")).toBe("lamp"));
    await screen.findByRole("option", { name: "Home & Kitchen" });
    change("Category", "3");
    await waitFor(() => expect(listCalls().at(-1)!.get("categoryId")).toBe("3"));
    change("Status", "false");
    await waitFor(() => expect(listCalls().at(-1)!.get("active")).toBe("false"));
    expect(where()).toBe("/admin/products?q=lamp&categoryId=3&active=false");
  });

  it("pages with Next and Previous", async () => {
    listReply = (url) => {
      const n = Number(url.searchParams.get("page"));
      return json(page([{ ...lamp, name: `Item ${n + 1}` }], { page: n, totalElements: 45, totalPages: 3 }));
    };
    open("/admin/products");
    expect(await screen.findByText("Item 1")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    click("Next");
    expect(await screen.findByText("Item 2")).toBeInTheDocument();
    expect(where()).toBe("/admin/products?page=1");
  });

  it("says so when nothing matches", async () => {
    listReply = () => json(page([], { totalPages: 0 }));
    open("/admin/products?q=zzz");
    expect(await screen.findByText("No products match.")).toBeInTheDocument();
  });

  it("shows the expired-session message with a login link on a 401", async () => {
    listReply = () => json({ status: 401 }, 401);
    open("/admin/products");
    expect(await screen.findByRole("alert")).toHaveTextContent("Your session has expired. Please log in again.");
    expect(screen.getByRole("link", { name: "Log in" })).toHaveAttribute("href", "/login");
  });

  it("shows a permission message on a 403", async () => {
    listReply = () => json({ status: 403 }, 403);
    open("/admin/products");
    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have permission to do this.");
  });
});

describe("delete and restore", () => {
  it("asks first, and Cancel sends nothing", async () => {
    open("/admin/products");
    await screen.findByText("Desk Lamp");
    click("Delete Desk Lamp");
    expect(screen.getByText(/Hide “Desk Lamp” from the shop\?/)).toBeInTheDocument();
    click("Cancel");
    expect(screen.queryByText(/Hide “Desk Lamp”/)).not.toBeInTheDocument();
    expect(writes()).toHaveLength(0);
  });

  it("deletes after confirmation with a JSON DELETE, then reloads the list", async () => {
    open("/admin/products");
    await screen.findByText("Desk Lamp");
    const before = listCalls().length;
    click("Delete Desk Lamp");
    click("Yes, delete");
    expect(await screen.findByRole("status")).toHaveTextContent("“Desk Lamp” was deleted.");
    expect(writes()).toHaveLength(1);
    expect(writes()[0]).toMatchObject({ path: "/bff/admin/products/7", method: "DELETE", headers: { "Content-Type": "application/json" } });
    await waitFor(() => expect(listCalls().length).toBeGreaterThan(before));
  });

  it("restores with a JSON POST and reloads", async () => {
    open("/admin/products");
    await screen.findByText("Old Kettle");
    click("Restore Old Kettle");
    expect(await screen.findByRole("status")).toHaveTextContent("“Old Kettle” was restored.");
    expect(writes()[0]).toMatchObject({ path: "/bff/admin/products/8/restore", method: "POST", headers: { "Content-Type": "application/json" } });
  });

  it("shows the error when the delete fails", async () => {
    open("/admin/products");
    await screen.findByText("Desk Lamp");
    vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) =>
      init.method === "DELETE" ? json({ status: 502 }, 502) : json(page([lamp]))));
    click("Delete Desk Lamp");
    click("Yes, delete");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
  });
});

describe("add product", () => {
  const fillValid = async () => {
    await screen.findByRole("option", { name: "Electronics" });
    change("Category", "1");
    change("Name", "  New Lamp ");
    change("Description", "Warm light.");
    change("Price (LKR)", "1890.50");
    change("Stock", "5");
  };

  it("sends the checked values, returns to the list and says Product saved", async () => {
    open("/admin/products/new");
    await fillValid();
    click("Save product");
    expect(await screen.findByRole("status")).toHaveTextContent("Product saved.");
    expect(where()).toBe("/admin/products");
    expect(writes()).toHaveLength(1);
    expect(writes()[0]).toMatchObject({ path: "/bff/admin/products", method: "POST", headers: { "Content-Type": "application/json" } });
    // price and ids are numbers, the text is trimmed, an empty image address is left out
    expect(writes()[0]!.body).toEqual({ categoryId: 1, name: "New Lamp", description: "Warm light.", price: 1890.5, stockQuantity: 5, active: true });
  });

  it("sends the image address and the Active choice when they are set", async () => {
    open("/admin/products/new");
    await fillValid();
    change("Image address (optional)", "https://example.com/lamp.png");
    fireEvent.click(screen.getByLabelText(/Active/));
    click("Save product");
    await screen.findByRole("status");
    expect(writes()[0]!.body).toMatchObject({ imageUrl: "https://example.com/lamp.png", active: false });
  });

  it("an empty form shows a message per field and sends nothing", async () => {
    open("/admin/products/new");
    await screen.findByRole("option", { name: "Electronics" });
    change("Price (LKR)", "");
    click("Save product");
    expect(await screen.findByText("Choose a category.")).toBeInTheDocument();
    expect(screen.getByText("Enter a name.")).toBeInTheDocument();
    expect(screen.getByText("Enter a description.")).toBeInTheDocument();
    expect(screen.getByText(/Enter a price like 1890/)).toBeInTheDocument();
    expect(screen.getByLabelText("Name")).toHaveAttribute("aria-invalid", "true");
    expect(writes()).toHaveLength(0);
  });

  it.each([
    ["Price (LKR)", "-5"], ["Price (LKR)", "1.005"], ["Price (LKR)", "12345678901"], ["Price (LKR)", "abc"], ["Price (LKR)", "1e3"],
    ["Stock", "-1"], ["Stock", "1.5"], ["Stock", "many"],
    ["Image address (optional)", "javascript:alert(1)"], ["Image address (optional)", "ftp://example.com/x"],
    ["Name", "x".repeat(161)],
  ])("refuses %s = %s without sending anything", async (label, value) => {
    open("/admin/products/new");
    await fillValid();
    change(label, value);
    click("Save product");
    await waitFor(() => expect(screen.getByLabelText(label)).toHaveAttribute("aria-invalid", "true"));
    expect(writes()).toHaveLength(0);
  });

  it("accepts a 160 character name and a price without decimals", async () => {
    open("/admin/products/new");
    await fillValid();
    change("Name", "y".repeat(160));
    change("Price (LKR)", "1890");
    click("Save product");
    await screen.findByRole("status");
    expect((writes()[0]!.body as { price: number }).price).toBe(1890);
  });

  it("shows Catalog's field errors next to the fields", async () => {
    writeReply = () => json({ title: "Invalid request", status: 400, errors: [{ field: "price", message: "numeric value out of bounds" }, { field: "name", message: "size must be between 1 and 160" }] }, 400);
    open("/admin/products/new");
    await fillValid();
    click("Save product");
    expect(await screen.findByText("numeric value out of bounds")).toBeInTheDocument();
    expect(screen.getByText("size must be between 1 and 160")).toBeInTheDocument();
    expect(where()).toBe("/admin/products/new");
  });

  it("shows Catalog's message when the category does not exist", async () => {
    writeReply = () => json({ title: "Invalid request", status: 400, detail: "Category 9999 does not exist." }, 400);
    open("/admin/products/new");
    await fillValid();
    click("Save product");
    expect(await screen.findByRole("alert")).toHaveTextContent("Category 9999 does not exist.");
  });

  it("shows the expired-session message when saving with a stale session", async () => {
    writeReply = () => json({ status: 401 }, 401);
    open("/admin/products/new");
    await fillValid();
    click("Save product");
    expect(await screen.findByRole("alert")).toHaveTextContent("Your session has expired");
  });
});

describe("edit product", () => {
  it("is filled in from the product, including an inactive one", async () => {
    open("/admin/products/8/edit");
    expect(await screen.findByRole("heading", { name: "Edit product" })).toBeInTheDocument();
    expect(screen.getByLabelText("Name")).toHaveValue("Old Kettle");
    expect(screen.getByLabelText("Price (LKR)")).toHaveValue("1890.50");
    expect(screen.getByLabelText("Stock")).toHaveValue("0");
    expect(screen.getByLabelText("Image address (optional)")).toHaveValue("https://example.com/k.png");
    expect(screen.getByLabelText(/Active/)).not.toBeChecked();
    await waitFor(() => expect(screen.getByLabelText("Category")).toHaveValue("3"));
  });

  it("saves with a JSON PUT and returns to the list", async () => {
    open("/admin/products/7/edit");
    await screen.findByDisplayValue("Desk Lamp");
    change("Name", "Desk Lamp Pro");
    change("Price (LKR)", "4999.99");
    click("Save product");
    expect(await screen.findByRole("status")).toHaveTextContent("Product saved.");
    expect(writes()[0]).toMatchObject({ path: "/bff/admin/products/7", method: "PUT", headers: { "Content-Type": "application/json" } });
    expect(writes()[0]!.body).toEqual({ categoryId: 1, name: "Desk Lamp Pro", description: "Bright.", price: 4999.99, stockQuantity: 12, active: true });
  });

  it("clearing the image address leaves it out of the update", async () => {
    open("/admin/products/8/edit");
    await screen.findByDisplayValue("Old Kettle");
    change("Image address (optional)", "");
    click("Save product");
    await screen.findByRole("status");
    expect(writes()[0]!.body).not.toHaveProperty("imageUrl");
  });

  it("says Product not found for an unknown product", async () => {
    open("/admin/products/999/edit");
    expect(await screen.findByRole("heading", { name: "Product not found" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to products" })).toHaveAttribute("href", "/admin/products");
  });

  it("does not ask the server when the id is not a number", async () => {
    open("/admin/products/abc/edit");
    expect(await screen.findByRole("heading", { name: "Product not found" })).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith("/bff/admin/products/abc"))).toBe(false);
  });
});
