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
const USER = "7b1d3c4e-5f60-4a71-8b92-0c1d2e3f4a5b";

const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status });

interface Call {
  host: string;
  method: string;
  url: URL;
  headers: Record<string, string>;
  body?: unknown;
}

// A fake Auth login and me, plus fake admin APIs of Auth, Catalog and Order. Every admin call is recorded.
let calls: Call[];
let reply: (call: Call) => Response | Promise<Response>;

function fakeFetch() {
  return vi.fn(async (input: string, init: RequestInit = {}) => {
    const url = new URL(input);
    const headers = (init.headers ?? {}) as Record<string, string>;
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    if (url.host === "auth" && url.pathname === "/api/v1/auth/login") {
      const role = body.email === "a@x.com" ? "ADMIN" : "CUSTOMER";
      return json(200, { accessToken: `access-${role}`, tokenType: "Bearer", expiresIn: 900, refreshToken: "refresh-1" });
    }
    if (url.host === "auth" && url.pathname === "/api/v1/auth/me") {
      return json(200, { id: "u1", role: headers.Authorization === "Bearer access-ADMIN" ? "ADMIN" : "CUSTOMER" });
    }
    const call = { host: url.host, method: init.method ?? "GET", url, headers, body };
    calls.push(call);
    return reply(call);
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

type Verb = "get" | "post";
const ROUTES: [Verb, string][] = [
  ["get", "/bff/admin/users"],
  ["post", `/bff/admin/users/${USER}/lock`],
  ["post", `/bff/admin/users/${USER}/unlock`],
  ["get", "/bff/admin/orders"],
  ["get", "/bff/admin/orders/5"],
  ["post", "/bff/admin/orders/5/process"],
  ["post", "/bff/admin/orders/5/ship"],
  ["post", "/bff/admin/orders/5/deliver"],
  ["post", "/bff/admin/orders/5/refund"],
  ["get", "/bff/admin/low-stock"],
  ["get", "/bff/admin/dashboard"],
  ["get", "/bff/admin/audit"],
];

describe("who may use the admin routes", () => {
  it("answer 401 without a session and call no service", async () => {
    const app = makeApp();
    for (const [verb, path] of ROUTES) {
      const res = await request(app)[verb](path).set("Origin", ORIGIN).send({});
      expect(res.status, `${verb} ${path}`).toBe(401);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 403 to a customer and call no service", async () => {
    const app = makeApp();
    const cookie = await login(app, "c@x.com");
    for (const [verb, path] of ROUTES) {
      const res = await request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie).send({});
      expect(res.status, `${verb} ${path}`).toBe(403);
    }
    expect(calls).toHaveLength(0);
  });

  it("answer 403 to a state-changing request from another origin, without an Origin, or that is not JSON", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    for (const [verb, path] of ROUTES.filter(([v]) => v === "post")) {
      const other = await request(app)[verb](path).set("Origin", "http://evil.example").set("Cookie", cookie).send({});
      expect(other.status, `${path} other origin`).toBe(403);
      const none = await request(app)[verb](path).set("Cookie", cookie).send({});
      expect(none.status, `${path} no origin`).toBe(403);
      const form = await request(app)[verb](path).set("Origin", ORIGIN).set("Cookie", cookie).type("form").send("a=b");
      expect(form.status, `${path} not JSON`).toBe(403);
    }
    expect(calls).toHaveLength(0);
  });

  it("are never cached", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    expect((await request(app).get("/bff/admin/users").set("Cookie", cookie)).headers["cache-control"]).toBe("no-store");
  });
});

describe("users and orders", () => {
  it("forward the user list with the token and only role, status, page and size", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = () => json(200, { items: [], totalItems: 0 });

    const res = await request(app)
      .get("/bff/admin/users?role=CUSTOMER&status=LOCKED&page=1&size=5&sort=email&admin=true&role=ADMIN")
      .set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body).toEqual({ items: [], totalItems: 0 });
    const call = calls[0]!;
    expect(call.host).toBe("auth");
    expect(call.method).toBe("GET");
    expect(call.url.pathname).toBe("/api/v1/admin/users");
    expect(call.headers.Authorization).toBe("Bearer access-ADMIN");
    // the repeated "role" is ignored, and "sort" and "admin" never travel
    expect(Object.fromEntries(call.url.searchParams)).toEqual({ status: "LOCKED", page: "1", size: "5" });
  });

  it("forward lock and unlock to Auth with the token and no body", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    for (const action of ["lock", "unlock"]) {
      await request(app).post(`/bff/admin/users/${USER}/${action}`).set("Origin", ORIGIN).set("Cookie", cookie).send({ role: "ADMIN" });
    }
    expect(calls.map((c) => `${c.host} ${c.method} ${c.url.pathname}`)).toEqual([
      `auth POST /api/v1/admin/users/${USER}/lock`,
      `auth POST /api/v1/admin/users/${USER}/unlock`,
    ]);
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-ADMIN" && c.body === undefined)).toBe(true);
  });

  it("forward the order list with only status, customerId, page and size", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");

    await request(app)
      .get(`/bff/admin/orders?status=PAID&customerId=${USER}&page=2&size=10&sort=id&x=1`)
      .set("Cookie", cookie);

    const call = calls[0]!;
    expect(call.host).toBe("order");
    expect(call.url.pathname).toBe("/api/v1/admin/orders");
    expect(call.headers.Authorization).toBe("Bearer access-ADMIN");
    expect(Object.fromEntries(call.url.searchParams)).toEqual({ status: "PAID", customerId: USER, page: "2", size: "10" });
  });

  it("forward the order detail and each order action to Order with the token", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    await request(app).get("/bff/admin/orders/5").set("Cookie", cookie);
    for (const action of ["process", "ship", "deliver", "refund"]) {
      await request(app).post(`/bff/admin/orders/5/${action}`).set("Origin", ORIGIN).set("Cookie", cookie).send({ status: "DELIVERED" });
    }
    expect(calls.map((c) => `${c.host} ${c.method} ${c.url.pathname}`)).toEqual([
      "order GET /api/v1/admin/orders/5",
      "order POST /api/v1/admin/orders/5/process",
      "order POST /api/v1/admin/orders/5/ship",
      "order POST /api/v1/admin/orders/5/deliver",
      "order POST /api/v1/admin/orders/5/refund",
    ]);
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-ADMIN")).toBe(true);
    expect(calls.slice(1).every((c) => c.body === undefined)).toBe(true); // nothing from the browser is forwarded
  });

  it("answer 404 without calling a service when an id is not valid", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    for (const path of ["/bff/admin/orders/abc", "/bff/admin/orders/1.5", "/bff/admin/orders/5%2F..%2Fx/ship"]) {
      expect((await request(app).get(path).set("Cookie", cookie)).status, path).toBe(404);
    }
    for (const id of ["1", "not-a-uuid", "..%2Fsecret", `${USER}x`]) {
      const res = await request(app).post(`/bff/admin/users/${id}/lock`).set("Origin", ORIGIN).set("Cookie", cookie).send({});
      expect(res.status, id).toBe(404);
    }
    expect(calls).toHaveLength(0);
  });

  it("pass the services' problem details through unchanged", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) =>
      call.host === "order"
        ? json(409, { title: "Order cannot move forward", status: 409, detail: "has a refund in progress" })
        : json(409, { title: "Conflict", status: 409, detail: "cannot lock an admin" });

    const order = await request(app).post("/bff/admin/orders/5/ship").set("Origin", ORIGIN).set("Cookie", cookie).send({});
    const user = await request(app).post(`/bff/admin/users/${USER}/lock`).set("Origin", ORIGIN).set("Cookie", cookie).send({});

    expect(order.status).toBe(409);
    expect(order.headers["content-type"]).toContain("application/problem+json");
    expect(order.body.detail).toBe("has a refund in progress");
    expect(user.status).toBe(409);
    expect(user.body.detail).toBe("cannot lock an admin");
  });

  it("answer 502 problem details when Order or Auth is unreachable", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = () => {
      throw new TypeError("fetch failed");
    };
    const order = await request(app).get("/bff/admin/orders").set("Cookie", cookie);
    const user = await request(app).get("/bff/admin/users").set("Cookie", cookie);
    expect(order.status).toBe(502);
    expect(order.body.detail).toContain("Order");
    expect(user.status).toBe(502);
    expect(user.body.detail).toContain("Auth");
  });
});

describe("low stock", () => {
  it("forwards threshold, page and size to Catalog with the token", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");

    await request(app).get("/bff/admin/low-stock?threshold=3&page=1&size=10&active=false&sort=price").set("Cookie", cookie);

    const call = calls[0]!;
    expect(call.host).toBe("catalog");
    expect(call.url.pathname).toBe("/api/v1/admin/products/low-stock");
    expect(call.headers.Authorization).toBe("Bearer access-ADMIN");
    expect(Object.fromEntries(call.url.searchParams)).toEqual({ threshold: "3", page: "1", size: "10" });
  });
});

describe("dashboard", () => {
  const ORDERS = { totalOrders: 3, revenue: { net: 100 } };
  const CUSTOMERS = { total: 4, active: 3, locked: 1, registeredLast7Days: 2 };
  const ok = (call: Call) => {
    if (call.host === "order") return json(200, ORDERS);
    if (call.host === "auth") return json(200, CUSTOMERS);
    return json(200, { content: [], totalElements: 7 });
  };

  it("shapes one answer from Order, Auth and Catalog", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = ok;

    const res = await request(app).get("/bff/admin/dashboard").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body).toEqual({
      orders: { status: "OK", data: ORDERS },
      customers: { status: "OK", data: CUSTOMERS },
      lowStock: { status: "OK", data: { count: 7 } },
    });
  });

  it("forwards the token, only the allowed parameters, and asks Catalog for a one-row page", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = ok;

    await request(app).get("/bff/admin/dashboard?period=LAST_7_DAYS&threshold=9&size=50&page=3&x=1").set("Cookie", cookie);

    const by = Object.fromEntries(calls.map((c) => [c.host, c]));
    expect(by.order!.url.pathname).toBe("/api/v1/admin/orders/summary");
    expect(Object.fromEntries(by.order!.url.searchParams)).toEqual({ period: "LAST_7_DAYS" });
    expect(by.auth!.url.pathname).toBe("/api/v1/admin/users/summary");
    expect(by.auth!.url.search).toBe("");
    expect(by.catalog!.url.pathname).toBe("/api/v1/admin/products/low-stock");
    expect(Object.fromEntries(by.catalog!.url.searchParams)).toEqual({ threshold: "9", size: "1" });
    expect(calls.every((c) => c.headers.Authorization === "Bearer access-ADMIN")).toBe(true);
  });

  it.each(["order", "auth", "catalog"])("still shows the other parts when %s is unreachable", async (down) => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) => {
      if (call.host === down) throw new TypeError("fetch failed");
      return ok(call);
    };

    const res = await request(app).get("/bff/admin/dashboard").set("Cookie", cookie);

    expect(res.status).toBe(200);
    const parts = { order: "orders", auth: "customers", catalog: "lowStock" } as const;
    for (const [host, key] of Object.entries(parts)) {
      expect(res.body[key].status, `${key} when ${down} is down`).toBe(host === down ? "UNAVAILABLE" : "OK");
    }
    expect(res.body[parts[down as keyof typeof parts]].data).toBeUndefined();
  });

  it.each([500, 503, 401, 403, 404])("marks a part UNAVAILABLE when its service answers %i", async (status) => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) => (call.host === "order" ? json(status, { title: "x" }) : ok(call));

    const res = await request(app).get("/bff/admin/dashboard").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body.orders).toEqual({ status: "UNAVAILABLE" });
    expect(res.body.customers.status).toBe("OK");
  });

  it("marks low stock UNAVAILABLE when Catalog's answer has no total", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) => (call.host === "catalog" ? json(200, { content: [] }) : ok(call));
    const res = await request(app).get("/bff/admin/dashboard").set("Cookie", cookie);
    expect(res.body.lowStock).toEqual({ status: "UNAVAILABLE" });
  });

  it("relays a service's 400 (a caller mistake such as a bad period)", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) => (call.host === "order" ? json(400, { title: "Bad Request", status: 400, detail: "Invalid period" }) : ok(call));

    const res = await request(app).get("/bff/admin/dashboard?period=YEAR").set("Cookie", cookie);

    expect(res.status).toBe(400);
    expect(res.headers["content-type"]).toContain("application/problem+json");
    expect(res.body.detail).toBe("Invalid period");
  });

  it("asks the three services at the same time, not one after another", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    // Every reply waits until all three calls have started. One after another, the first would wait for ever.
    let release!: () => void;
    const allStarted = new Promise<void>((resolve) => (release = resolve));
    reply = async (call) => {
      if (calls.length === 3) release();
      await allStarted;
      return ok(call);
    };

    const res = await request(app).get("/bff/admin/dashboard").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body.orders.status).toBe("OK");
  }, 4000);
});

describe("audit log", () => {
  const entry = (id: number, createdAt: string, action = "X") => ({
    id,
    actorId: USER,
    action,
    targetType: "T",
    targetId: String(id),
    details: null,
    createdAt,
  });
  const auditReply = (by: Record<string, unknown[]>) => (call: Call) => {
    const list = by[call.host] ?? [];
    // Auth pages as "items", the others as "content"
    return json(200, call.host === "auth" ? { items: list, page: 0 } : { content: list, page: 0 });
  };

  it("merges the three logs newest first and marks each entry with its service", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = auditReply({
      auth: [entry(2, "2027-01-02T10:00:00Z"), entry(1, "2027-01-02T08:00:00Z")],
      order: [entry(9, "2027-01-02T09:00:00Z"), entry(8, "2027-01-02T07:00:00Z")],
      catalog: [entry(5, "2027-01-02T11:00:00Z"), entry(4, "2027-01-02T06:00:00Z")],
    });

    const res = await request(app).get("/bff/admin/audit").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body.items.map((e: { service: string; id: number }) => `${e.service}:${e.id}`)).toEqual([
      "catalog:5", "auth:2", "order:9", "auth:1", "order:8", "catalog:4",
    ]);
    expect(res.body.services).toEqual({ auth: "OK", order: "OK", catalog: "OK" });
    expect(res.body.items[0]).toMatchObject({ service: "catalog", action: "X", createdAt: "2027-01-02T11:00:00Z" });
  });

  it("orders equal times by service, then newest id, and compares times as times", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = auditReply({
      auth: [entry(3, "2027-01-02T10:00:00.65Z"), entry(2, "2027-01-02T10:00:00Z")],
      order: [entry(7, "2027-01-02T10:00:00Z")],
      catalog: [entry(6, "2027-01-02T10:00:00Z"), entry(4, "2027-01-02T10:00:00.652Z")],
    });

    const res = await request(app).get("/bff/admin/audit").set("Cookie", cookie);

    // .652 is later than .65 even though "…00.65Z" sorts after "…00.652Z" as text
    expect(res.body.items.map((e: { service: string; id: number }) => `${e.service}:${e.id}`)).toEqual([
      "catalog:4", "auth:3", "auth:2", "order:7", "catalog:6",
    ]);
  });

  it("asks each service for the newest (page+1)*size entries with page 0, and slices the merged list", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    const time = (n: number) => `2027-01-02T10:00:${String(n).padStart(2, "0")}Z`;
    reply = auditReply({
      auth: [entry(1, time(50)), entry(2, time(40)), entry(3, time(30))],
      order: [entry(11, time(45)), entry(12, time(35)), entry(13, time(25))],
      catalog: [entry(21, time(55)), entry(22, time(20)), entry(23, time(10))],
    });

    const res = await request(app).get("/bff/admin/audit?page=1&size=3").set("Cookie", cookie);

    for (const call of calls) {
      expect(call.url.pathname).toBe("/api/v1/admin/audit");
      expect(Object.fromEntries(call.url.searchParams)).toEqual({ page: "0", size: "6" });
      expect(call.headers.Authorization).toBe("Bearer access-ADMIN");
    }
    // merged newest first: 21 1 11 | 2 12 3 | 13 22 23, and page 1 of size 3 is the middle group
    expect(res.body.items.map((e: { id: number }) => e.id)).toEqual([2, 12, 3]);
    expect(res.body).toMatchObject({ page: 1, size: 3 });
  });

  it("refuses a page beyond the newest 100 entries and bad paging without calling a service", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    for (const q of ["page=5&size=20", "size=51", "size=0", "page=-1", "size=abc", "page=1.5", "size=10&size=20"]) {
      expect((await request(app).get(`/bff/admin/audit?${q}`).set("Cookie", cookie)).status, q).toBe(400);
    }
    expect((await request(app).get("/bff/admin/audit?page=4&size=20").set("Cookie", cookie)).status).toBe(200);
    expect(calls).toHaveLength(3); // only the last, valid request called the three services
  });

  it("can be limited to one service", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = auditReply({ order: [entry(9, "2027-01-02T09:00:00Z")] });

    const res = await request(app).get("/bff/admin/audit?service=order").set("Cookie", cookie);

    expect(calls.map((c) => c.host)).toEqual(["order"]);
    expect(res.body.items).toHaveLength(1);
    expect(res.body.services).toEqual({ auth: "SKIPPED", order: "OK", catalog: "SKIPPED" });
    expect((await request(app).get("/bff/admin/audit?service=payment").set("Cookie", cookie)).status).toBe(400);
  });

  it("shows the entries of the services that answer and marks the one that does not", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) => {
      if (call.host === "order") throw new TypeError("fetch failed");
      if (call.host === "catalog") return json(503, { title: "down" });
      return auditReply({ auth: [entry(1, "2027-01-02T08:00:00Z")] })(call);
    };

    const res = await request(app).get("/bff/admin/audit").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body.items.map((e: { service: string }) => e.service)).toEqual(["auth"]);
    expect(res.body.services).toEqual({ auth: "OK", order: "UNAVAILABLE", catalog: "UNAVAILABLE" });
  });

  it("forwards actor and action, and validates them first", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = auditReply({});

    await request(app).get(`/bff/admin/audit?actor=${USER}&action=USER_LOCKED&sort=id&x=1`).set("Cookie", cookie);

    for (const call of calls) {
      expect(Object.fromEntries(call.url.searchParams)).toEqual({ page: "0", size: "20", actor: USER, action: "USER_LOCKED" });
    }
    calls.length = 0;
    for (const q of ["actor=not-a-uuid", "action=user_locked", "action=A;DROP", "action=" + "A".repeat(41), "actor=1&actor=2"]) {
      expect((await request(app).get(`/bff/admin/audit?${q}`).set("Cookie", cookie)).status, q).toBe(400);
    }
    expect(calls).toHaveLength(0);
  });

  it("treats a 400 for the action filter as 'none from this service', and answers 400 only if all refuse", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = (call) =>
      call.host === "auth"
        ? json(200, { items: [entry(1, "2027-01-02T08:00:00Z", "USER_LOCKED")], page: 0 })
        : json(400, { title: "Bad Request", status: 400 });

    const some = await request(app).get("/bff/admin/audit?action=USER_LOCKED").set("Cookie", cookie);
    expect(some.status).toBe(200);
    expect(some.body.items).toHaveLength(1);
    expect(some.body.services).toEqual({ auth: "OK", order: "OK", catalog: "OK" });

    reply = () => json(400, { title: "Bad Request", status: 400 });
    const none = await request(app).get("/bff/admin/audit?action=NOPE").set("Cookie", cookie);
    expect(none.status).toBe(400);
  });

  it("drops entries that have no usable time or id instead of failing", async () => {
    const app = makeApp();
    const cookie = await login(app, "a@x.com");
    reply = auditReply({ auth: [entry(1, "2027-01-02T08:00:00Z"), { id: 2, createdAt: "not a time" }, { createdAt: "2027-01-02T09:00:00Z" }, "x"] });

    const res = await request(app).get("/bff/admin/audit").set("Cookie", cookie);

    expect(res.status).toBe(200);
    expect(res.body.items.map((e: { id: number }) => e.id)).toEqual([1]);
  });
});
