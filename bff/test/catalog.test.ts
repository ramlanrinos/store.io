import request from "supertest";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp } from "../src/app.js";
import { loadConfig } from "../src/config.js";

const ORIGIN = "http://localhost:8080";
const env = {
  AUTH_URL: "http://auth",
  CATALOG_URL: "http://catalog",
  CART_URL: "http://cart",
  ORDER_URL: "http://order",
  PAYMENT_URL: "http://payment",
};

const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status });

interface Call {
  method: string;
  url: URL;
  auth?: string;
  body?: unknown;
}

// Fake Auth (login and me only) and a fake Catalog. Every Catalog call is recorded.
let catalogCalls: Call[];
let catalogReply: (call: Call) => Response;

function fakeFetch() {
  return vi.fn(async (input: string, init: RequestInit = {}) => {
    const url = new URL(input);
    const headers = (init.headers ?? {}) as Record<string, string>;
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    if (url.host === "auth") {
      if (url.pathname === "/api/v1/auth/login") {
        const role = body.email === "a@x.com" ? "ADMIN" : "CUSTOMER";
        return json(200, { accessToken: `access-${role}`, tokenType: "Bearer", expiresIn: 900, refreshToken: "refresh-1" });
      }
      if (url.pathname === "/api/v1/auth/me") {
        return json(200, { id: "u1", role: headers.Authorization === "Bearer access-ADMIN" ? "ADMIN" : "CUSTOMER" });
      }
      return json(404, {});
    }
    if (url.host === "catalog") {
      const call = { method: init.method ?? "GET", url, auth: headers.Authorization, body };
      catalogCalls.push(call);
      return catalogReply(call);
    }
    throw new Error(`unexpected host ${url.host}`);
  });
}

const makeApp = () => createApp(loadConfig(env));

async function login(app: ReturnType<typeof makeApp>, email: string) {
  const res = await request(app).post("/bff/auth/login").set("Origin", ORIGIN).send({ email, password: "secret-pass-1" });
  return (res.headers["set-cookie"] as unknown as string[])[0]!.split(";")[0]!;
}

const page = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

beforeEach(() => {
  catalogCalls = [];
  catalogReply = () => json(200, page);
  vi.stubGlobal("fetch", fakeFetch());
});
afterEach(() => vi.unstubAllGlobals());

describe("public catalog routes", () => {
  it("need no session and send no token to Catalog", async () => {
    const app = makeApp();
    for (const path of ["/bff/catalog/categories", "/bff/catalog/products", "/bff/catalog/products/7"]) {
      const res = await request(app).get(path);
      expect(res.status).toBe(200);
    }
    expect(catalogCalls.map((c) => c.url.pathname)).toEqual([
      "/api/v1/categories",
      "/api/v1/products",
      "/api/v1/products/7",
    ]);
    expect(catalogCalls.every((c) => c.auth === undefined)).toBe(true);
  });

  it("forward only the allowed query parameters", async () => {
    await request(makeApp()).get(
      "/bff/catalog/products?q=mouse&categoryId=1&minPrice=10&maxPrice=99&sort=price,asc&page=2&size=5&active=false&evil=1",
    );
    const sent = Object.fromEntries(catalogCalls[0]!.url.searchParams);
    expect(sent).toEqual({ q: "mouse", categoryId: "1", minPrice: "10", maxPrice: "99", sort: "price,asc", page: "2", size: "5" });
  });

  it("ignore a repeated parameter instead of guessing which value to use", async () => {
    await request(makeApp()).get("/bff/catalog/products?q=a&q=b");
    expect(catalogCalls[0]!.url.searchParams.has("q")).toBe(false);
  });

  it("pass Catalog's answer through unchanged", async () => {
    const body = { content: [{ id: 1, name: "Mouse", price: 1890 }], page: 0, size: 20, totalElements: 1, totalPages: 1 };
    catalogReply = () => json(200, body);
    const res = await request(makeApp()).get("/bff/catalog/products");
    expect(res.body).toEqual(body);
  });

  it("pass Catalog's 400 and 404 problem details through", async () => {
    catalogReply = () => json(400, { title: "Invalid request", status: 400, detail: "sort must be one of" });
    const bad = await request(makeApp()).get("/bff/catalog/products?sort=password");
    expect(bad.status).toBe(400);
    expect(bad.headers["content-type"]).toContain("application/problem+json");
    expect(bad.body.detail).toBe("sort must be one of");

    catalogReply = () => json(404, { title: "Product not found", status: 404 });
    expect((await request(makeApp()).get("/bff/catalog/products/99")).status).toBe(404);
  });

  it("answer 404 without calling Catalog when the id is not a number", async () => {
    const app = makeApp();
    for (const id of ["abc", "..%2Fadmin%2Fproducts", "1.5", "-1", "1e3", "99999999999999999999"]) {
      expect((await request(app).get(`/bff/catalog/products/${id}`)).status).toBe(404);
    }
    expect(catalogCalls).toHaveLength(0);
  });

  it("answer 502 problem details when Catalog is unreachable", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await request(makeApp()).get("/bff/catalog/products");
    expect(res.status).toBe(502);
    expect(res.headers["content-type"]).toContain("application/problem+json");
    expect(res.body.detail).toBe("Catalog service unavailable");
  });

  it("answer 502 when Catalog replies with something that is not JSON", async () => {
    catalogReply = () => new Response("<html>oops</html>", { status: 200 });
    expect((await request(makeApp()).get("/bff/catalog/categories")).status).toBe(502);
  });
});

describe("admin product routes", () => {
  const routes: [string, string][] = [
    ["get", "/bff/admin/products"],
    ["get", "/bff/admin/products/1"],
    ["post", "/bff/admin/products"],
    ["put", "/bff/admin/products/1"],
    ["delete", "/bff/admin/products/1"],
    ["post", "/bff/admin/products/1/restore"],
  ];
  type Method = "get" | "post" | "put" | "delete";
  const send = (app: ReturnType<typeof makeApp>, method: string, path: string, cookie?: string) => {
    let req = request(app)[method as Method](path).set("Origin", ORIGIN).send({});
    if (cookie) req = req.set("Cookie", cookie);
    return req;
  };

  it("are 401 without a session and 403 for a customer, and never reach Catalog", async () => {
    const app = makeApp();
    const customer = await login(app, "c@x.com");
    for (const [method, path] of routes) {
      expect((await send(app, method, path)).status, `${method} ${path} anonymous`).toBe(401);
      expect((await send(app, method, path, customer)).status, `${method} ${path} customer`).toBe(403);
    }
    expect(catalogCalls).toHaveLength(0);
  });

  it("let an admin through and forward the session's access token", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    for (const [method, path] of routes) {
      catalogCalls = [];
      catalogReply = () => json(200, { ok: true });
      const res = await send(app, method, path, admin);
      expect(res.status, `${method} ${path}`).toBe(200);
      expect(catalogCalls).toHaveLength(1);
      expect(catalogCalls[0]!.auth).toBe("Bearer access-ADMIN");
      expect(catalogCalls[0]!.url.pathname).toBe(path.replace("/bff/admin", "/api/v1/admin"));
    }
  });

  it("never show the access token to the browser", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    const res = await request(app).get("/bff/admin/products").set("Cookie", admin);
    expect(JSON.stringify(res.body) + JSON.stringify(res.headers)).not.toContain("access-ADMIN");
  });

  it("forward the JSON body of a create and an update", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    const product = { categoryId: 1, name: "Lamp", description: "d", price: 12.5, stockQuantity: 3 };
    catalogReply = () => json(201, { id: 5, ...product });
    const created = await request(app).post("/bff/admin/products").set("Origin", ORIGIN).set("Cookie", admin).send(product);
    expect(created.status).toBe(201);
    expect(catalogCalls[0]!.body).toEqual(product);

    catalogReply = () => json(200, { id: 5, ...product, name: "Lamp 2" });
    await request(app).put("/bff/admin/products/5").set("Origin", ORIGIN).set("Cookie", admin).send({ ...product, name: "Lamp 2" });
    expect(catalogCalls[1]!.method).toBe("PUT");
    expect((catalogCalls[1]!.body as { name: string }).name).toBe("Lamp 2");
  });

  it("answer a delete with Catalog's 204 and no body", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    catalogReply = () => json(204);
    const res = await request(app).delete("/bff/admin/products/5").set("Origin", ORIGIN).set("Cookie", admin).send({});
    expect(res.status).toBe(204);
    expect(res.text).toBe("");
  });

  it("forward only the allowed query parameters, including active", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    await request(app).get("/bff/admin/products?q=x&active=false&size=10&evil=1").set("Cookie", admin);
    expect(Object.fromEntries(catalogCalls[0]!.url.searchParams)).toEqual({ q: "x", active: "false", size: "10" });
  });

  it("pass Catalog's validation errors through", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    catalogReply = () => json(400, { title: "Invalid request", status: 400, errors: [{ field: "price", message: "must be >= 0" }] });
    const res = await request(app).post("/bff/admin/products").set("Origin", ORIGIN).set("Cookie", admin).send({ price: -1 });
    expect(res.status).toBe(400);
    expect(res.body.errors[0].field).toBe("price");
  });

  it("answer 404 without calling Catalog when the id is not a number", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    const res = await request(app).delete("/bff/admin/products/..%2Fping").set("Origin", ORIGIN).set("Cookie", admin).send({});
    expect(res.status).toBe(404);
    expect(catalogCalls).toHaveLength(0);
  });

  it("refuse writes from another origin or without JSON, before Catalog is called", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    const product = { name: "x" };
    const wrongOrigin = await request(app).post("/bff/admin/products").set("Origin", "http://evil.example").set("Cookie", admin).send(product);
    expect(wrongOrigin.status).toBe(403);
    const form = await request(app).post("/bff/admin/products").set("Origin", ORIGIN).set("Cookie", admin).type("form").send("name=x");
    expect(form.status).toBe(403);
    expect(catalogCalls).toHaveLength(0);
  });

  it("are never cached", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    const res = await request(app).get("/bff/admin/products").set("Cookie", admin);
    expect(res.headers["cache-control"]).toBe("no-store");
  });

  it("answer 502 problem details when Catalog is down", async () => {
    const app = makeApp();
    const admin = await login(app, "a@x.com");
    catalogReply = () => {
      throw new Error("refused");
    };
    const res = await request(app).get("/bff/admin/products").set("Cookie", admin);
    expect(res.status).toBe(502);
    expect(res.body.detail).toBe("Catalog service unavailable");
  });
});
