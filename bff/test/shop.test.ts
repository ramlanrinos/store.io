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
  host: string;
  method: string;
  url: URL;
  headers: Record<string, string>;
  body?: unknown;
}

// A fake Auth (login and me) plus a fake Cart, Order and Payment. Every call to them is recorded.
let calls: Call[];
let reply: (call: Call) => Response;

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
    if (url.host === "cart" || url.host === "order" || url.host === "payment") {
      const call = { host: url.host, method: init.method ?? "GET", url, headers, body };
      calls.push(call);
      return reply(call);
    }
    throw new Error(`unexpected host ${url.host}`);
  });
}

const makeApp = () => createApp(loadConfig(env));

async function login(app: ReturnType<typeof makeApp>, email: string) {
  const res = await request(app).post("/bff/auth/login").set("Origin", ORIGIN).send({ email, password: "secret-pass-1" });
  return (res.headers["set-cookie"] as unknown as string[])[0]!.split(";")[0]!;
}

beforeEach(() => {
  calls = [];
  reply = () => json(200, {});
  vi.stubGlobal("fetch", fakeFetch());
});
afterEach(() => vi.unstubAllGlobals());

type Verb = "get" | "post" | "put" | "delete";
const ALL: [Verb, string][] = [
  ["get", "/bff/cart"],
  ["post", "/bff/cart/items"],
  ["put", "/bff/cart/items/1"],
  ["delete", "/bff/cart/items/1"],
  ["delete", "/bff/cart"],
  ["post", "/bff/orders"],
  ["get", "/bff/orders"],
  ["get", "/bff/orders/1"],
  ["post", "/bff/orders/1/cancel"],
  ["post", "/bff/orders/1/pay"],
  ["get", "/bff/payments/1"],
  ["get", "/bff/payments/1/transactions"],
];

describe("who may use the cart and order routes", () => {
  it("answer 401 without a session and call no service", async () => {
    const app = makeApp();
    for (const [verb, path] of ALL) {
      const res = await request(app)[verb](path).set("Origin", ORIGIN).send({});
      expect(res.status, `${verb} ${path}`).toBe(401);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 403 to an admin and call no service", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    for (const [verb, path] of ALL) {
      const res = await request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie).send({});
      expect(res.status, `${verb} ${path}`).toBe(403);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 403 to a state-changing request from another origin", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const [verb, path] of ALL.filter(([v]) => v !== "get")) {
      const res = await request(app)[verb](path).set("Origin", "http://evil.example").set("Cookie", cookie).send({});
      expect(res.status, `${verb} ${path}`).toBe(403);
      const noOrigin = await request(app)[verb](path).set("Cookie", cookie).send({});
      expect(noOrigin.status, `${verb} ${path} without Origin`).toBe(403);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 403 to a state-changing request that is not JSON", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const res = await request(app)
      .post("/bff/orders")
      .set("Origin", ORIGIN)
      .set("Cookie", cookie)
      .type("form")
      .send("shipping=x");
    expect(res.status).toBe(403);
    expect(calls).toHaveLength(0);
  });

  it("need a JSON body on writes, so body-less calls must send {}", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const bare = await request(app).delete("/bff/cart/items/1").set("Origin", ORIGIN).set("Cookie", cookie);
    expect(bare.status).toBe(403);
    const withBody = await request(app).delete("/bff/cart/items/1").set("Origin", ORIGIN).set("Cookie", cookie).send({});
    expect(withBody.status).toBe(200);
  });

  it("allow GET without an Origin header", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    expect((await request(app).get("/bff/cart").set("Cookie", cookie)).status).toBe(200);
  });

  it("are never cached", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    expect((await request(app).get("/bff/cart").set("Cookie", cookie)).headers["cache-control"]).toBe("no-store");
    expect((await request(app).get("/bff/orders").set("Cookie", cookie)).headers["cache-control"]).toBe("no-store");
  });
});

describe("cart routes", () => {
  it("forward each call to Cart with the session's access token", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const send = (verb: Verb, path: string, body?: object) => {
      const r = request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie);
      return body ? r.send(body) : r.send({});
    };

    await send("get", "/bff/cart");
    await send("post", "/bff/cart/items", { productId: 1, quantity: 2 });
    await send("put", "/bff/cart/items/1", { quantity: 3 });
    await send("delete", "/bff/cart/items/1");
    await send("delete", "/bff/cart");

    expect(calls.map((c) => `${c.method} ${c.host}${c.url.pathname}`)).toEqual([
      "GET cart/api/v1/cart",
      "POST cart/api/v1/cart/items",
      "PUT cart/api/v1/cart/items/1",
      "DELETE cart/api/v1/cart/items/1",
      "DELETE cart/api/v1/cart",
    ]);
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-CUSTOMER")).toBe(true);
    expect(calls[1]!.body).toEqual({ productId: 1, quantity: 2 });
    expect(calls[2]!.body).toEqual({ quantity: 3 });
    expect(calls[3]!.body).toBeUndefined(); // the {} that satisfied the CSRF guard is not forwarded
    expect(calls[4]!.body).toBeUndefined();
  });

  it("pass Cart's answer through unchanged", async () => {
    const cart = { items: [{ productId: 1, name: "Mouse", unitPrice: 150.5, quantity: 2, lineTotal: 301, available: true }], total: 301, itemCount: 2 };
    reply = () => json(200, cart);
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const res = await request(app).get("/bff/cart").set("Cookie", cookie);
    expect(res.status).toBe(200);
    expect(res.body).toEqual(cart);
  });

  it("pass Cart's problem details and 204 through unchanged", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");

    reply = () => json(409, { title: "Cart is full", status: 409, detail: "A cart holds at most 50 products." });
    const full = await request(app).post("/bff/cart/items").set("Origin", ORIGIN).set("Cookie", cookie).send({ productId: 51, quantity: 1 });
    expect(full.status).toBe(409);
    expect(full.headers["content-type"]).toContain("application/problem+json");
    expect(full.body).toEqual({ title: "Cart is full", status: 409, detail: "A cart holds at most 50 products." });

    reply = () => json(404, { title: "Product not available", status: 404 });
    expect((await request(app).post("/bff/cart/items").set("Origin", ORIGIN).set("Cookie", cookie).send({ productId: 9, quantity: 1 })).status).toBe(404);

    reply = () => json(503, { title: "Catalog unavailable", status: 503 });
    expect((await request(app).get("/bff/cart").set("Cookie", cookie)).status).toBe(503);

    reply = () => json(204);
    const gone = await request(app).delete("/bff/cart").set("Origin", ORIGIN).set("Cookie", cookie).send({});
    expect(gone.status).toBe(204);
    expect(gone.text).toBe("");
  });

  it("answer 404 without calling Cart when the product id is not a number", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const id of ["abc", "..%2Finternal%2Fcarts", "1.5", "-1", "1e3", "99999999999999999999"]) {
      expect((await request(app).put(`/bff/cart/items/${id}`).set("Origin", ORIGIN).set("Cookie", cookie).send({ quantity: 1 })).status).toBe(404);
      expect((await request(app).delete(`/bff/cart/items/${id}`).set("Origin", ORIGIN).set("Cookie", cookie).send({})).status).toBe(404);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 502 problem details when Cart is unreachable", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await request(app).get("/bff/cart").set("Cookie", cookie);
    expect(res.status).toBe(502);
    expect(res.headers["content-type"]).toContain("application/problem+json");
    expect(res.body.detail).toBe("Cart service unavailable");
  });
});

describe("order routes", () => {
  const address = { shipping: { name: "Nimal Perera", line1: "12 Galle Road", city: "Colombo", phone: "0771234567" } };

  it("forward each call to Order with the session's access token", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const w = (verb: Verb, path: string) => request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie);

    await w("post", "/bff/orders").send(address);
    await w("get", "/bff/orders");
    await w("get", "/bff/orders/7");
    await w("post", "/bff/orders/7/cancel").send({});

    expect(calls.map((c) => `${c.method} ${c.host}${c.url.pathname}`)).toEqual([
      "POST order/api/v1/orders",
      "GET order/api/v1/orders",
      "GET order/api/v1/orders/7",
      "POST order/api/v1/orders/7/cancel",
    ]);
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-CUSTOMER")).toBe(true);
    expect(calls[0]!.body).toEqual(address);
    expect(calls[3]!.body).toBeUndefined();
  });

  it("pass the created order, the stock problem and the order pages through unchanged", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const order = { id: 1, status: "CONFIRMED", total: 400.99, items: [{ productId: 1, name: "Mouse", unitPrice: 150.5, quantity: 2, lineTotal: 301 }] };

    reply = () => json(201, order);
    const created = await request(app).post("/bff/orders").set("Origin", ORIGIN).set("Cookie", cookie).send(address);
    expect(created.status).toBe(201);
    expect(created.body).toEqual(order);

    const problem = {
      title: "Insufficient stock",
      status: 409,
      errors: [{ productId: 3, requested: 5, available: 2, reason: "INSUFFICIENT_STOCK" }],
    };
    reply = () => json(409, problem);
    const short = await request(app).post("/bff/orders").set("Origin", ORIGIN).set("Cookie", cookie).send(address);
    expect(short.status).toBe(409);
    expect(short.headers["content-type"]).toContain("application/problem+json");
    expect(short.body).toEqual(problem);

    const page = { content: [{ id: 1, status: "CONFIRMED", total: 400.99 }], page: 0, size: 20, totalElements: 1, totalPages: 1 };
    reply = () => json(200, page);
    expect((await request(app).get("/bff/orders").set("Cookie", cookie)).body).toEqual(page);

    reply = () => json(404, { title: "Order not found", status: 404 });
    expect((await request(app).get("/bff/orders/99").set("Cookie", cookie)).status).toBe(404);
    reply = () => json(409, { title: "Order cannot be cancelled", status: 409 });
    expect((await request(app).post("/bff/orders/1/cancel").set("Origin", ORIGIN).set("Cookie", cookie).send({})).status).toBe(409);
  });

  it("forward only page and size", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    await request(app).get("/bff/orders?page=2&size=5&customerId=evil&sort=total&status=CANCELLED").set("Cookie", cookie);
    expect(Object.fromEntries(calls[0]!.url.searchParams)).toEqual({ page: "2", size: "5" });
  });

  it("answer 404 without calling Order when the order id is not a number", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const id of ["abc", "..%2Fadmin", "1.5", "-1", "99999999999999999999"]) {
      expect((await request(app).get(`/bff/orders/${id}`).set("Cookie", cookie)).status).toBe(404);
      expect((await request(app).post(`/bff/orders/${id}/cancel`).set("Origin", ORIGIN).set("Cookie", cookie).send({})).status).toBe(404);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 502 problem details when Order is unreachable", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await request(app).post("/bff/orders").set("Origin", ORIGIN).set("Cookie", cookie).send(address);
    expect(res.status).toBe(502);
    expect(res.body.detail).toBe("Order service unavailable");
  });
});

describe("checkout idempotency key", () => {
  const address = { shipping: { name: "Nimal Perera", line1: "12 Galle Road", city: "Colombo", phone: "0771234567" } };
  const post = (app: ReturnType<typeof makeApp>, cookie: string, path: string) =>
    request(app).post(path).set("Origin", ORIGIN).set("Cookie", cookie);

  it("is passed to Order untouched on checkout, with the token", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    await post(app, cookie, "/bff/orders").set("Idempotency-Key", "0b8f5b52-1d3e-4a49-9d7c-aaaaaaaaaaaa").send(address);

    expect(calls).toHaveLength(1);
    expect(calls[0]!.headers["Idempotency-Key"]).toBe("0b8f5b52-1d3e-4a49-9d7c-aaaaaaaaaaaa");
    expect(calls[0]!.headers.Authorization).toBe("Bearer access-CUSTOMER");
    expect(calls[0]!.body).toEqual(address);
  });

  it("is not invented when the browser sends none (Order answers 400)", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    reply = () => json(400, { title: "Missing header", status: 400 });
    const res = await post(app, cookie, "/bff/orders").send(address);

    expect(res.status).toBe(400);
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase())).not.toContain("idempotency-key");
  });

  it("passes Order's replay (200), 422 and 409 answers through unchanged", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const [status, title] of [[200, "replay"], [422, "Idempotency key reused"], [409, "Checkout in progress"]] as const) {
      reply = () => json(status, { id: 5, title, status });
      const res = await post(app, cookie, "/bff/orders").set("Idempotency-Key", "key-key-key-1").send(address);
      expect(res.status).toBe(status);
      expect(res.body.title).toBe(title);
    }
  });

  it("is passed on checkout only, never on pay, cancel or the reads", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const key = "key-key-key-2";
    await post(app, cookie, "/bff/orders/7/pay").set("Idempotency-Key", key).send({ scenario: "SUCCESS" });
    await post(app, cookie, "/bff/orders/7/cancel").set("Idempotency-Key", key).send({});
    await request(app).get("/bff/orders/7").set("Cookie", cookie).set("Idempotency-Key", key);
    await request(app).get("/bff/payments/5").set("Cookie", cookie).set("Idempotency-Key", key);

    expect(calls).toHaveLength(4);
    for (const call of calls) {
      expect(Object.keys(call.headers).map((h) => h.toLowerCase()), `${call.method} ${call.url.pathname}`).not.toContain("idempotency-key");
    }
  });
});

describe("pay route", () => {
  const post = (app: ReturnType<typeof makeApp>, cookie: string, path: string) =>
    request(app).post(path).set("Origin", ORIGIN).set("Cookie", cookie);

  it("forwards only the scenario, with the session's token", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const order = { id: 7, status: "PAID", total: 150.5, failedAttempts: 0, paymentPending: false };
    reply = () => json(200, order);

    const res = await post(app, cookie, "/bff/orders/7/pay").send({
      scenario: "SUCCESS",
      amount: 1,
      customerId: "evil",
      idempotencyKey: "mine",
    });

    expect(res.status).toBe(200);
    expect(res.body).toEqual(order);
    expect(calls).toHaveLength(1);
    expect(`${calls[0]!.method} ${calls[0]!.host}${calls[0]!.url.pathname}`).toBe("POST order/api/v1/orders/7/pay");
    expect(calls[0]!.headers.Authorization).toBe("Bearer access-CUSTOMER");
    expect(calls[0]!.body).toEqual({ scenario: "SUCCESS" });
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase())).not.toContain("idempotency-key");
  });

  it("accepts each allowed scenario", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const scenario of ["SUCCESS", "DECLINED", "DELAYED"]) {
      expect((await post(app, cookie, "/bff/orders/7/pay").send({ scenario })).status).toBe(200);
    }
    expect(calls.map((c) => (c.body as { scenario: string }).scenario)).toEqual(["SUCCESS", "DECLINED", "DELAYED"]);
  });

  it("answers 400 without calling Order for a missing, wrong or odd scenario", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const bad: unknown[] = [{}, { scenario: "success" }, { scenario: "FREE" }, { scenario: 1 }, { scenario: ["SUCCESS"] }, { scenario: null }];
    for (const body of bad) {
      const res = await post(app, cookie, "/bff/orders/7/pay").send(body as object);
      expect(res.status, JSON.stringify(body)).toBe(400);
      expect(res.headers["content-type"]).toContain("application/problem+json");
    }
    expect(calls).toHaveLength(0);
  });

  it("passes Order's answers through: 409, 404 and 503", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const status of [409, 404, 503]) {
      reply = () => json(status, { type: "about:blank", title: "x", status });
      const res = await post(app, cookie, "/bff/orders/7/pay").send({ scenario: "SUCCESS" });
      expect(res.status).toBe(status);
      expect(res.body.status).toBe(status);
    }
  });

  it("answers 404 without calling Order when the id is not a number", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const id of ["abc", "..%2Fadmin", "1.5", "-1"]) {
      expect((await post(app, cookie, `/bff/orders/${id}/pay`).send({ scenario: "SUCCESS" })).status).toBe(404);
    }
    expect(calls).toHaveLength(0);
  });

  it("answers 502 problem details when Order is unreachable", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await post(app, cookie, "/bff/orders/7/pay").send({ scenario: "SUCCESS" });
    expect(res.status).toBe(502);
    expect(res.body.detail).toBe("Order service unavailable");
  });

  it("passes the refund of a PAID order (cancel) through", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    reply = () => json(200, { id: 7, status: "REFUNDED" });
    const res = await post(app, cookie, "/bff/orders/7/cancel").send({});
    expect(res.status).toBe(200);
    expect(res.body.status).toBe("REFUNDED");
    expect(calls[0]!.url.pathname).toBe("/api/v1/orders/7/cancel");
    reply = () => json(503, { status: 503 });
    expect((await post(app, cookie, "/bff/orders/7/cancel").send({})).status).toBe(503);
  });
});

describe("payment routes", () => {
  it("forward a payment and its transactions to Payment with the session's token", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const payment = { id: 5, orderId: 7, status: "SUCCEEDED", amount: 150.5 };
    const transactions = [{ type: "CHARGE", amount: 150.5 }];
    reply = (call) => json(200, call.url.pathname.endsWith("/transactions") ? transactions : payment);

    const one = await request(app).get("/bff/payments/5").set("Cookie", cookie);
    const history = await request(app).get("/bff/payments/5/transactions?customerId=evil").set("Cookie", cookie);

    expect(one.body).toEqual(payment);
    expect(history.body).toEqual(transactions);
    expect(calls.map((c) => `${c.method} ${c.host}${c.url.pathname}${c.url.search}`)).toEqual([
      "GET payment/api/v1/payments/5",
      "GET payment/api/v1/payments/5/transactions",
    ]);
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-CUSTOMER")).toBe(true);
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase())).not.toContain("x-internal-key");
  });

  it("pass Payment's 404 through (someone else's payment looks like a missing one)", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    reply = () => json(404, { type: "about:blank", title: "Not Found", status: 404 });
    expect((await request(app).get("/bff/payments/5").set("Cookie", cookie)).status).toBe(404);
    expect((await request(app).get("/bff/payments/5/transactions").set("Cookie", cookie)).status).toBe(404);
  });

  it("answer 404 without calling Payment when the id is not a number", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const id of ["abc", "..%2Fadmin", "1.5", "-1"]) {
      expect((await request(app).get(`/bff/payments/${id}`).set("Cookie", cookie)).status).toBe(404);
      expect((await request(app).get(`/bff/payments/${id}/transactions`).set("Cookie", cookie)).status).toBe(404);
    }
    expect(calls).toHaveLength(0);
  });

  it("do not reach Payment's internal API", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const path of ["/bff/payments/internal/payments/5", "/bff/payments/5/refund", "/bff/internal/payments/5"]) {
      for (const verb of ["get", "post"] as const) {
        const res = await request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie).send({});
        expect(res.status, `${verb} ${path}`).toBe(404);
      }
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 502 problem details when Payment is unreachable", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await request(app).get("/bff/payments/5").set("Cookie", cookie);
    expect(res.status).toBe(502);
    expect(res.body.detail).toBe("Payment service unavailable");
  });
});

describe("internal paths", () => {
  it("are not reachable through the BFF, and the internal key is never sent", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    const paths = [
      "/bff/internal/carts/1",
      "/bff/cart/internal/carts/1",
      "/bff/cart/api/v1/internal/carts/1",
      "/bff/orders/internal/stock/reservations",
      "/bff/api/v1/internal/stock/reservations/1",
      "/bff/catalog/internal/stock/reservations",
      "/api/v1/internal/carts/1",
    ];
    for (const path of paths) {
      for (const verb of ["get", "post", "delete"] as const) {
        const res = await request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie).send({});
        expect(res.status, `${verb} ${path}`).toBe(404);
      }
    }
    expect(calls).toHaveLength(0);

    // And a normal call carries no internal key header.
    await request(app).get("/bff/cart").set("Cookie", cookie);
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase())).not.toContain("x-internal-key");
  });
});
