import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

const categories = [
  { id: 1, name: "Electronics", slug: "electronics" },
  { id: 2, name: "Books", slug: "books" },
];
const mouse = { id: 7, categoryId: 1, categoryName: "Electronics", name: "Wireless Optical Mouse", description: "Quiet clicks.\nLong battery.", price: 1890, stockQuantity: 120, imageUrl: null };
const novel = { id: 8, categoryId: 2, categoryName: "Books", name: "Sea Novel", description: "A story.", price: 2500.5, stockQuantity: 0, imageUrl: "https://example.com/novel.png" };

const page = (content: unknown[], overrides: object = {}) => ({
  content, page: 0, size: 12, totalElements: content.length, totalPages: 1, ...overrides,
});

// A fake BFF for the catalog. Every request is recorded; `productsReply` decides what the list answers.
let requests: string[];
let productsReply: (url: URL) => Response | Promise<Response>;
let productReply: (id: string) => Response;

beforeEach(() => {
  requests = [];
  productsReply = () => json(page([mouse, novel]));
  productReply = (id) => (id === "7" ? json(mouse) : id === "8" ? json(novel) : json({ status: 404 }, 404));
  vi.stubGlobal("fetch", vi.fn(async (path: string) => {
    requests.push(path);
    const url = new URL(path, "http://localhost");
    if (url.pathname === "/bff/auth/me") return json({ status: 401 }, 401); // a visitor
    if (url.pathname === "/bff/catalog/categories") return json(categories);
    if (url.pathname === "/bff/catalog/products") return productsReply(url);
    const detail = /^\/bff\/catalog\/products\/(.+)$/.exec(url.pathname);
    if (detail) return productReply(detail[1]!);
    return json({}, 404);
  }));
});
afterEach(() => vi.unstubAllGlobals());

// Shows the current URL, so tests can check that the search lives in the address bar.
function Where() {
  const l = useLocation();
  return <output data-testid="where">{l.pathname + l.search}</output>;
}
const open = (path: string) => render(<MemoryRouter initialEntries={[path]}><App /><Where /></MemoryRouter>);
const where = () => screen.getByTestId("where").textContent;
const productCalls = () => requests.filter((r) => r.startsWith("/bff/catalog/products?")).map((r) => new URL(r, "http://localhost").searchParams);
const lastCall = () => productCalls().at(-1)!;

describe("product list", () => {
  it("is open to a visitor and shows name, category, price and stock", async () => {
    open("/");
    expect(await screen.findByText("Wireless Optical Mouse")).toBeInTheDocument();
    const card = screen.getByText("Wireless Optical Mouse").closest("li")!;
    expect(within(card).getByText("Electronics")).toBeInTheDocument();
    expect(within(card).getByText(/1,890\.00/)).toBeInTheDocument();
    expect(within(card).getByText("In stock")).toBeInTheDocument();
    const other = screen.getByText("Sea Novel").closest("li")!;
    expect(within(other).getByText(/2,500\.50/)).toBeInTheDocument();
    expect(within(other).getByText("Out of stock")).toBeInTheDocument();
    expect(screen.getByText(/2 products · page 1 of 1/)).toBeInTheDocument();
  });

  it("asks the BFF for the first page of 12, newest first", async () => {
    open("/");
    await screen.findByText("Wireless Optical Mouse");
    expect(Object.fromEntries(lastCall())).toEqual({ sort: "createdAt,desc", page: "0", size: "12" });
  });

  it("shows a placeholder without an image and the picture when there is one", async () => {
    open("/");
    await screen.findByText("Sea Novel");
    expect(screen.getAllByRole("img", { name: "No image available" })).toHaveLength(1);
    expect(screen.getByRole("img", { name: "Sea Novel" })).toHaveAttribute("src", "https://example.com/novel.png");
  });

  it("links each card to its detail page", async () => {
    open("/");
    expect(await screen.findByRole("link", { name: /Wireless Optical Mouse/ })).toHaveAttribute("href", "/products/7");
  });

  it("fills the category list", async () => {
    open("/");
    expect(await screen.findByRole("option", { name: "Books" })).toBeInTheDocument();
  });
});

describe("search and filters", () => {
  it("search sends q to the BFF and puts it in the URL", async () => {
    open("/");
    await screen.findByText("Wireless Optical Mouse");
    fireEvent.change(screen.getByLabelText("Search"), { target: { value: "  mouse " } });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(lastCall().get("q")).toBe("mouse"));
    expect(where()).toBe("/?q=mouse");
  });

  it("price fields send minPrice and maxPrice", async () => {
    open("/");
    await screen.findByText("Wireless Optical Mouse");
    fireEvent.change(screen.getByLabelText("Min price (LKR)"), { target: { value: "100" } });
    fireEvent.change(screen.getByLabelText("Max price (LKR)"), { target: { value: "5000" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(lastCall().get("maxPrice")).toBe("5000"));
    expect(lastCall().get("minPrice")).toBe("100");
  });

  it("the category filter applies at once", async () => {
    open("/");
    await screen.findByRole("option", { name: "Books" });
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "2" } });
    await waitFor(() => expect(lastCall().get("categoryId")).toBe("2"));
    expect(where()).toBe("/?categoryId=2");
  });

  it("the sort menu applies at once", async () => {
    open("/");
    await screen.findByText("Wireless Optical Mouse");
    fireEvent.change(screen.getByLabelText("Sort by"), { target: { value: "price,asc" } });
    await waitFor(() => expect(lastCall().get("sort")).toBe("price,asc"));
    expect(where()).toBe("/?sort=price%2Casc");
  });

  it("reads the whole search from the URL, so a shared link works", async () => {
    open("/?q=lamp&categoryId=2&minPrice=10&sort=name%2Casc&page=3");
    await screen.findByText("Wireless Optical Mouse");
    expect(Object.fromEntries(lastCall())).toEqual({ q: "lamp", categoryId: "2", minPrice: "10", sort: "name,asc", page: "3", size: "12" });
    expect(screen.getByLabelText("Search")).toHaveValue("lamp");
    expect(screen.getByLabelText("Sort by")).toHaveValue("name,asc");
  });

  it("changing a filter goes back to page 0", async () => {
    open("/?page=4");
    await screen.findByText("Wireless Optical Mouse");
    fireEvent.change(screen.getByLabelText("Sort by"), { target: { value: "name,asc" } });
    await waitFor(() => expect(lastCall().get("sort")).toBe("name,asc"));
    expect(lastCall().get("page")).toBe("0");
  });

  it("Clear filters removes them", async () => {
    open("/?q=mouse");
    await screen.findByText("Wireless Optical Mouse");
    fireEvent.click(screen.getByRole("link", { name: "Clear filters" }));
    await waitFor(() => expect(where()).toBe("/"));
    expect(screen.getByLabelText("Search")).toHaveValue("");
    expect(screen.queryByRole("link", { name: "Clear filters" })).not.toBeInTheDocument();
  });

  it("ignores a broken page number", async () => {
    open("/?page=abc");
    await screen.findByText("Wireless Optical Mouse");
    expect(lastCall().get("page")).toBe("0");
  });
});

describe("paging", () => {
  beforeEach(() => {
    productsReply = (url) => {
      const n = Number(url.searchParams.get("page"));
      return json(page([{ ...mouse, id: 100 + n, name: `Item on page ${n + 1}` }], { page: n, totalElements: 30, totalPages: 3 }));
    };
  });

  it("Next and Previous move through the pages", async () => {
    open("/");
    expect(await screen.findByText("Item on page 1")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Item on page 2")).toBeInTheDocument();
    expect(where()).toBe("/?page=1");
    fireEvent.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("Item on page 1")).toBeInTheDocument();
    expect(where()).toBe("/");
  });

  it("disables Next on the last page", async () => {
    open("/?page=2");
    expect(await screen.findByText("Item on page 3")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();
    expect(screen.getByText(/30 products · page 3 of 3/)).toBeInTheDocument();
  });
});

describe("states", () => {
  it("shows Loading… first", async () => {
    productsReply = () => new Promise<Response>(() => {}); // never answers
    open("/");
    expect(await screen.findByText("Loading…")).toBeInTheDocument();
  });

  it("says so when nothing matches", async () => {
    productsReply = () => json(page([], { totalPages: 0 }));
    open("/?q=zzz");
    expect(await screen.findByText("No products match your search.")).toBeInTheDocument();
  });

  it("shows Catalog's message for a bad request", async () => {
    productsReply = () => json({ title: "Invalid request", status: 400, detail: "minPrice must not be greater than maxPrice." }, 400);
    open("/?minPrice=9&maxPrice=1");
    expect(await screen.findByRole("alert")).toHaveTextContent("minPrice must not be greater than maxPrice.");
  });

  it("shows a friendly message when the server is down", async () => {
    productsReply = () => json({ status: 502 }, 502);
    open("/");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
  });

  it("a slow old answer never replaces a newer one", async () => {
    let releaseOld: (r: Response) => void = () => {};
    productsReply = (url) =>
      url.searchParams.get("q") === "old"
        ? new Promise<Response>((resolve) => { releaseOld = resolve; })
        : json(page([{ ...mouse, name: "Newer result" }]));
    open("/?q=old");
    await waitFor(() => expect(productCalls()).toHaveLength(1));
    fireEvent.change(screen.getByLabelText("Search"), { target: { value: "new" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByText("Newer result")).toBeInTheDocument();
    releaseOld(json(page([{ ...mouse, name: "Older result" }])));
    await new Promise((r) => setTimeout(r, 20));
    expect(screen.queryByText("Older result")).not.toBeInTheDocument();
    expect(screen.getByText("Newer result")).toBeInTheDocument();
  });
});

describe("product detail", () => {
  it("shows the full product to a visitor", async () => {
    open("/products/7");
    expect(await screen.findByRole("heading", { name: "Wireless Optical Mouse" })).toBeInTheDocument();
    expect(screen.getByText("Electronics")).toBeInTheDocument();
    expect(screen.getByText(/1,890\.00/)).toBeInTheDocument();
    expect(screen.getByText("In stock")).toBeInTheDocument();
    expect(screen.getByText(/Quiet clicks\./)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Back to products/ })).toHaveAttribute("href", "/");
  });

  it("says Product not found for an unknown product", async () => {
    open("/products/999");
    expect(await screen.findByRole("heading", { name: "Product not found" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to products" })).toBeInTheDocument();
  });

  it("does not even ask the server when the id is not a number", async () => {
    open("/products/abc");
    expect(await screen.findByRole("heading", { name: "Product not found" })).toBeInTheDocument();
    expect(requests.some((r) => r.startsWith("/bff/catalog/products/"))).toBe(false);
  });

  it("shows an error when the server is down", async () => {
    productReply = () => json({ status: 502 }, 502);
    open("/products/7");
    expect(await screen.findByRole("alert")).toHaveTextContent("The server is not available");
  });

  it("is reachable by clicking a card", async () => {
    open("/");
    fireEvent.click(await screen.findByRole("link", { name: /Sea Novel/ }));
    expect(await screen.findByRole("heading", { name: "Sea Novel" })).toBeInTheDocument();
    expect(where()).toBe("/products/8");
  });
});
