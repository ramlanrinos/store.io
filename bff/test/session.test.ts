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
  RATE_LIMIT_MAX: "5",
};

const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status });

// A fake Auth service. Each call is recorded so tests can check what the BFF sent.
let calls: { method: string; path: string; auth?: string; body?: unknown }[];
let users: Record<string, { password: string; id: string; role: string }>;
let tokenCounter: number;
let expiresIn: number;
let refreshReply: () => Response;

function fakeAuth() {
  return vi.fn(async (url: string, init: RequestInit = {}) => {
    const path = new URL(url).pathname;
    const headers = (init.headers ?? {}) as Record<string, string>;
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    calls.push({ method: init.method ?? "GET", path, auth: headers.Authorization, body });
    if (path === "/api/v1/auth/register") return json(201, { id: "u-new", email: body.email, role: "CUSTOMER" });
    if (path === "/api/v1/auth/login") {
      const u = users[body.email];
      if (!u || u.password !== body.password) return json(401, { title: "Unauthorized", status: 401 });
      return json(200, { accessToken: `access-${u.id}-${++tokenCounter}`, tokenType: "Bearer", expiresIn, refreshToken: `refresh-${tokenCounter}` });
    }
    if (path === "/api/v1/auth/me") {
      const u = Object.values(users).find((x) => headers.Authorization?.includes(`-${x.id}-`));
      return u ? json(200, { id: u.id, role: u.role }) : json(401, { status: 401 });
    }
    if (path === "/api/v1/auth/refresh") return refreshReply();
    if (path === "/api/v1/auth/logout") return json(204);
    if (path === "/api/v1/admin/ping") return json(200, { status: "ok" });
    return json(404, { status: 404 });
  });
}

let clock: number;
const makeApp = () => createApp(loadConfig(env), { now: () => clock });

const post = (app: ReturnType<typeof makeApp>, path: string, body: unknown = {}) =>
  request(app).post(path).set("Origin", ORIGIN).send(body as object);

async function login(app: ReturnType<typeof makeApp>, email: string, password = "secret-pass-1") {
  const res = await post(app, "/bff/auth/login", { email, password });
  return { res, cookie: (res.headers["set-cookie"] as unknown as string[] | undefined)?.[0]?.split(";")[0] };
}

beforeEach(() => {
  calls = [];
  tokenCounter = 0;
  clock = 1_000_000;
  expiresIn = 900;
  users = {
    "c@x.com": { password: "secret-pass-1", id: "cust", role: "CUSTOMER" },
    "a@x.com": { password: "secret-pass-1", id: "admin", role: "ADMIN" },
  };
  refreshReply = () => json(200, { accessToken: `access-cust-r${++tokenCounter}`, tokenType: "Bearer", expiresIn: 900, refreshToken: `refresh-r${tokenCounter}` });
  vi.stubGlobal("fetch", fakeAuth());
});
afterEach(() => vi.unstubAllGlobals());

describe("login", () => {
  it("sets an HttpOnly SameSite=Lax cookie and returns only id and role", async () => {
    const { res } = await login(makeApp(), "c@x.com");
    expect(res.status).toBe(200);
    expect(res.body).toEqual({ id: "cust", role: "CUSTOMER" });
    const cookie = (res.headers["set-cookie"] as unknown as string[])[0]!;
    expect(cookie).toMatch(/^sid=[A-Za-z0-9_-]{43};/);
    expect(cookie).toContain("HttpOnly");
    expect(cookie).toContain("SameSite=Lax");
    expect(cookie).not.toContain("Secure");
    expect(JSON.stringify(res.body)).not.toContain("access");
    expect(res.headers["cache-control"]).toBe("no-store");
  });

  it("returns Auth's 401 and sets no cookie on a wrong password", async () => {
    const res = await post(makeApp(), "/bff/auth/login", { email: "c@x.com", password: "wrong" });
    expect(res.status).toBe(401);
    expect(res.headers["set-cookie"]).toBeUndefined();
  });

  it("gives a new session id on every login", async () => {
    const app = makeApp();
    const a = await login(app, "c@x.com");
    const b = await login(app, "c@x.com");
    expect(a.cookie).not.toBe(b.cookie);
  });

  it("replaces the old session of the same browser", async () => {
    const app = makeApp();
    const a = await login(app, "c@x.com");
    await request(app).post("/bff/auth/login").set("Origin", ORIGIN).set("Cookie", a.cookie!).send({ email: "c@x.com", password: "secret-pass-1" });
    expect((await request(app).get("/bff/auth/me").set("Cookie", a.cookie!)).status).toBe(401);
  });

  it("answers 502 when Auth is unreachable", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await post(makeApp(), "/bff/auth/login", { email: "c@x.com", password: "x" });
    expect(res.status).toBe(502);
    expect(res.headers["content-type"]).toContain("application/problem+json");
  });
});

describe("register", () => {
  it("passes the request to Auth, returns 201 and sets no cookie", async () => {
    const res = await post(makeApp(), "/bff/auth/register", { email: "n@x.com", password: "secret-pass-1", role: "ADMIN" });
    expect(res.status).toBe(201);
    expect(res.headers["set-cookie"]).toBeUndefined();
    // The BFF forwards only email and password: a client cannot smuggle in a role.
    expect(calls[0]!.body).toEqual({ email: "n@x.com", password: "secret-pass-1" });
  });
});

describe("GET /bff/auth/me", () => {
  it("is 401 without a cookie", async () => {
    expect((await request(makeApp()).get("/bff/auth/me")).status).toBe(401);
  });

  it("is 401 with an unknown session id", async () => {
    expect((await request(makeApp()).get("/bff/auth/me").set("Cookie", "sid=nope")).status).toBe(401);
  });

  it("returns the signed-in user", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "a@x.com");
    const res = await request(app).get("/bff/auth/me").set("Cookie", cookie!);
    expect(res.body).toEqual({ id: "admin", role: "ADMIN" });
  });
});

describe("logout", () => {
  it("revokes the refresh token, deletes the session and clears the cookie", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    const res = await request(app).post("/bff/auth/logout").set("Origin", ORIGIN).set("Cookie", cookie!).send({});
    expect(res.status).toBe(204);
    expect((res.headers["set-cookie"] as unknown as string[])[0]).toContain("Max-Age=0");
    expect(calls.find((c) => c.path === "/api/v1/auth/logout")!.body).toEqual({ refreshToken: "refresh-1" });
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(401);
  });

  it("is 204 even without a session", async () => {
    expect((await post(makeApp(), "/bff/auth/logout")).status).toBe(204);
  });

  it("still ends the session when Auth is down", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    vi.stubGlobal("fetch", vi.fn(async () => Promise.reject(new Error("refused"))));
    const res = await request(app).post("/bff/auth/logout").set("Origin", ORIGIN).set("Cookie", cookie!).send({});
    expect(res.status).toBe(204);
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(401);
  });
});

describe("CSRF guard", () => {
  it("rejects a POST without Origin", async () => {
    const res = await request(makeApp()).post("/bff/auth/login").send({ email: "c@x.com", password: "secret-pass-1" });
    expect(res.status).toBe(403);
    expect(calls).toHaveLength(0);
  });

  it("rejects a POST from another origin", async () => {
    const res = await request(makeApp()).post("/bff/auth/login").set("Origin", "http://evil.example").send({});
    expect(res.status).toBe(403);
  });

  it("rejects a POST that is not JSON", async () => {
    const res = await request(makeApp()).post("/bff/auth/login").set("Origin", ORIGIN).type("form").send("email=c@x.com");
    expect(res.status).toBe(403);
  });

  it("does not need Origin for GET", async () => {
    expect((await request(makeApp()).get("/bff/auth/me")).status).toBe(401);
  });

  it("rejects malformed JSON with 400", async () => {
    const res = await request(makeApp()).post("/bff/auth/login").set("Origin", ORIGIN).type("json").send("{bad");
    expect(res.status).toBe(400);
  });
});

describe("admin routes", () => {
  it("is 401 without a session", async () => {
    expect((await request(makeApp()).get("/bff/admin/ping")).status).toBe(401);
  });

  it("is 403 for a customer and never reaches Auth", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    calls = [];
    const res = await request(app).get("/bff/admin/ping").set("Cookie", cookie!);
    expect(res.status).toBe(403);
    expect(calls).toHaveLength(0);
  });

  it("is 200 for an admin and forwards the access token to Auth", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "a@x.com");
    const res = await request(app).get("/bff/admin/ping").set("Cookie", cookie!);
    expect(res.status).toBe(200);
    expect(calls.at(-1)!.auth).toMatch(/^Bearer access-admin-/);
  });
});

describe("rate limiting", () => {
  it("answers 429 after the limit and allows again in the next minute", async () => {
    const app = makeApp();
    for (let i = 0; i < 5; i++) expect((await post(app, "/bff/auth/login", { email: "c@x.com", password: "bad" })).status).toBe(401);
    const blocked = await post(app, "/bff/auth/login", { email: "c@x.com", password: "secret-pass-1" });
    expect(blocked.status).toBe(429);
    expect(blocked.headers["retry-after"]).toBeDefined();
    clock += 61_000;
    expect((await post(app, "/bff/auth/login", { email: "c@x.com", password: "secret-pass-1" })).status).toBe(200);
  });

  it("limits register too", async () => {
    const app = makeApp();
    for (let i = 0; i < 5; i++) await post(app, "/bff/auth/register", { email: "n@x.com", password: "p" });
    expect((await post(app, "/bff/auth/register", { email: "n@x.com", password: "p" })).status).toBe(429);
  });
});

describe("session lifetime", () => {
  it("ends after the idle timeout", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    clock += 31 * 60_000;
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(401);
  });

  it("is kept alive by activity but ends at the absolute timeout", async () => {
    expiresIn = 100_000; // keep the access token valid, so only the store decides
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    for (let i = 0; i < 16; i++) {
      clock += 29 * 60_000; // 16 x 29 min = 7 h 44 min: always inside the idle timeout, under the 8 h limit
      expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(200);
    }
    clock += 29 * 60_000; // now 8 h 13 min old: still active, but past the absolute limit
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(401);
  });
});

describe("token refresh", () => {
  it("refreshes an access token that is about to expire", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "a@x.com");
    clock += 850_000; // 50 s left, under the 60 s margin
    refreshReply = () => json(200, { accessToken: "access-admin-new", tokenType: "Bearer", expiresIn: 900, refreshToken: "refresh-new" });
    await request(app).get("/bff/admin/ping").set("Cookie", cookie!);
    expect(calls.filter((c) => c.path === "/api/v1/auth/refresh")).toHaveLength(1);
    expect(calls.find((c) => c.path === "/api/v1/auth/refresh")!.body).toEqual({ refreshToken: "refresh-1" });
    expect(calls.at(-1)!.auth).toBe("Bearer access-admin-new");
  });

  it("does not refresh a token that is still fresh", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    await request(app).get("/bff/auth/me").set("Cookie", cookie!);
    expect(calls.some((c) => c.path === "/api/v1/auth/refresh")).toBe(false);
  });

  it("shares one refresh between parallel requests", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "a@x.com");
    clock += 850_000;
    refreshReply = () => json(200, { accessToken: "access-admin-new", tokenType: "Bearer", expiresIn: 900, refreshToken: "refresh-new" });
    const results = await Promise.all([1, 2, 3].map(() => request(app).get("/bff/auth/me").set("Cookie", cookie!)));
    expect(results.map((r) => r.status)).toEqual([200, 200, 200]);
    expect(calls.filter((c) => c.path === "/api/v1/auth/refresh")).toHaveLength(1);
  });

  it("ends the session when Auth rejects the refresh token", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    clock += 850_000;
    refreshReply = () => json(401, { status: 401 });
    const res = await request(app).get("/bff/auth/me").set("Cookie", cookie!);
    expect(res.status).toBe(401);
    clock -= 850_000;
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(401);
  });

  it("answers 502 and keeps the session when Auth is down during refresh", async () => {
    const app = makeApp();
    const { cookie } = await login(app, "c@x.com");
    clock += 850_000;
    refreshReply = () => json(503, { status: 503 });
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(502);
    refreshReply = () => json(200, { accessToken: "access-cust-ok", tokenType: "Bearer", expiresIn: 900, refreshToken: "r2" });
    expect((await request(app).get("/bff/auth/me").set("Cookie", cookie!)).status).toBe(200);
  });
});
