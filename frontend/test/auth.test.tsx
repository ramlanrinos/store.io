import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "../src/App";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

// A fake BFF. `session` is who the cookie belongs to (null = visitor).
let session: { id: string; role: "CUSTOMER" | "ADMIN" } | null;
let accounts: Record<string, { password: string; id: string; role: "CUSTOMER" | "ADMIN" }>;
let calls: { path: string; method: string; headers: Record<string, string>; body?: unknown }[];
let loginReply: (() => Response) | null;

beforeEach(() => {
  session = null;
  calls = [];
  loginReply = null;
  accounts = {
    "c@x.com": { password: "secret-pass-1", id: "cust", role: "CUSTOMER" },
    "a@x.com": { password: "secret-pass-1", id: "admin", role: "ADMIN" },
  };
  vi.stubGlobal("fetch", vi.fn(async (path: string, init: RequestInit = {}) => {
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    calls.push({ path, method: init.method ?? "GET", headers: (init.headers ?? {}) as Record<string, string>, body });
    if (path === "/bff/auth/me") return session ? json(session) : json({ status: 401 }, 401);
    if (path === "/bff/auth/login") {
      if (loginReply) return loginReply();
      const a = accounts[body.email];
      if (!a || a.password !== body.password) return json({ title: "Unauthorized", status: 401 }, 401);
      session = { id: a.id, role: a.role };
      return json(session);
    }
    if (path === "/bff/auth/register") return json({ id: "new" }, 201);
    if (path === "/bff/auth/logout") {
      session = null;
      return new Response(null, { status: 204 });
    }
    if (path === "/bff/catalog/categories") return json([]);
    if (path.startsWith("/bff/catalog/products")) return json({ content: [], page: 0, size: 12, totalElements: 0, totalPages: 0 });
    if (path === "/bff/admin/ping") return session?.role === "ADMIN" ? json({ status: "ok" }) : json({ status: 403 }, 403);
    return json({}, 404);
  }));
});
afterEach(() => vi.unstubAllGlobals());

const open = (path: string) => render(<MemoryRouter initialEntries={[path]}><App /></MemoryRouter>);
// Waits for the form: the app first asks /me who the visitor is and shows "Loading…" meanwhile.
const fill = async (email: string, password: string) => {
  fireEvent.change(await screen.findByLabelText("Email"), { target: { value: email } });
  fireEvent.change(screen.getByLabelText("Password"), { target: { value: password } });
};
const submit = (name: string) => fireEvent.click(screen.getByRole("button", { name }));

describe("role redirect after login", () => {
  it("sends a customer to the storefront", async () => {
    open("/login");
    await fill("c@x.com", "secret-pass-1");
    submit("Log in");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
  });

  it("sends an admin to the admin page", async () => {
    open("/login");
    await fill("a@x.com", "secret-pass-1");
    submit("Log in");
    expect(await screen.findByRole("heading", { name: "Admin" })).toBeInTheDocument();
  });

  it("shows an error and stays on the login page after a wrong password", async () => {
    open("/login");
    await fill("c@x.com", "wrong-pass-1");
    submit("Log in");
    expect(await screen.findByRole("alert")).toHaveTextContent("Wrong email or password.");
    expect(screen.getByRole("heading", { name: "Log in" })).toBeInTheDocument();
  });

  it("shows a friendly message when rate limited", async () => {
    loginReply = () => json({ status: 429 }, 429);
    open("/login");
    await fill("c@x.com", "secret-pass-1");
    submit("Log in");
    expect(await screen.findByRole("alert")).toHaveTextContent("Too many attempts");
  });

  it("shows a message when the BFF is unreachable", async () => {
    loginReply = () => { throw new Error("network"); };
    open("/login");
    await fill("c@x.com", "secret-pass-1");
    submit("Log in");
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not reach the server");
  });
});

describe("route guards", () => {
  it("sends a visitor from a protected page to /login", async () => {
    open("/admin");
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
  });

  it("lets a visitor browse the storefront without logging in", async () => {
    open("/");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sign in" })).toBeInTheDocument();
  });

  it("sends a customer away from /admin to the storefront", async () => {
    session = { id: "cust", role: "CUSTOMER" };
    open("/admin");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
  });

  it("lets an admin browse the storefront at /", async () => {
    session = { id: "admin", role: "ADMIN" };
    open("/");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Sign in" })).not.toBeInTheDocument();
  });

  it("sends a signed-in user away from /login", async () => {
    session = { id: "cust", role: "CUSTOMER" };
    open("/login");
    expect(await screen.findByRole("heading", { name: "Products" })).toBeInTheDocument();
  });

  it("keeps /status public", async () => {
    vi.stubGlobal("fetch", vi.fn(async (path: string) =>
      path === "/bff/status" ? json({ services: { auth: "UP" } }) : json({}, 401)));
    open("/status");
    expect(await screen.findByText("System status")).toBeInTheDocument();
  });
});

describe("register", () => {
  it("rejects a weak password without calling the BFF", async () => {
    open("/register");
    await fill("n@x.com", "short");
    submit("Register");
    expect(await screen.findByRole("alert")).toHaveTextContent("8 to 72");
    expect(calls.some((c) => c.path === "/bff/auth/register")).toBe(false);
  });

  it("rejects an invalid email", async () => {
    open("/register");
    await fill("not-an-email", "secret-pass-1");
    submit("Register");
    expect(await screen.findByRole("alert")).toHaveTextContent("valid email");
  });

  it("shows a confirmation on success and does not log in", async () => {
    open("/register");
    await fill("n@x.com", "secret-pass-1");
    submit("Register");
    expect(await screen.findByText("Account created")).toBeInTheDocument();
    expect(calls.find((c) => c.path === "/bff/auth/register")!.body).toEqual({ email: "n@x.com", password: "secret-pass-1" });
    expect(screen.getByRole("link", { name: "Log in" })).toBeInTheDocument();
  });

  it("explains a duplicate email", async () => {
    (fetch as ReturnType<typeof vi.fn>).mockImplementationOnce(async () => json({ status: 401 }, 401)); // /me
    (fetch as ReturnType<typeof vi.fn>).mockImplementationOnce(async () => json({ status: 409 }, 409)); // register
    open("/register");
    await screen.findByRole("heading", { name: "Create an account" });
    await fill("c@x.com", "secret-pass-1");
    submit("Register");
    expect(await screen.findByRole("alert")).toHaveTextContent("already exists");
  });
});

describe("logout and requests", () => {
  it("logs out and returns to /login", async () => {
    session = { id: "cust", role: "CUSTOMER" };
    open("/");
    fireEvent.click(await screen.findByRole("button", { name: "Log out" }));
    expect(await screen.findByRole("heading", { name: "Log in" })).toBeInTheDocument();
    expect(session).toBeNull();
  });

  it("sends every POST as JSON with the cookie, even an empty one", async () => {
    session = { id: "cust", role: "CUSTOMER" };
    open("/");
    fireEvent.click(await screen.findByRole("button", { name: "Log out" }));
    await waitFor(() => expect(calls.some((c) => c.path === "/bff/auth/logout")).toBe(true));
    const logout = calls.find((c) => c.path === "/bff/auth/logout")!;
    expect(logout.method).toBe("POST");
    expect(logout.headers["Content-Type"]).toBe("application/json");
    expect(logout.body).toEqual({});
  });

  it("lets an admin call the admin API from the admin page", async () => {
    session = { id: "admin", role: "ADMIN" };
    open("/admin");
    fireEvent.click(await screen.findByRole("button", { name: "Check admin API" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Admin API answered: ok");
  });
});
