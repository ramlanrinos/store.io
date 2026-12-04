import request from "supertest";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createApp } from "../src/app.js";
import { loadConfig } from "../src/config.js";

const env = {
  AUTH_URL: "http://auth",
  CATALOG_URL: "http://catalog",
  CART_URL: "http://cart",
  ORDER_URL: "http://order",
  PAYMENT_URL: "http://payment",
  PING_TIMEOUT_MS: "100",
};
const app = () => createApp(loadConfig(env));
const up = () => new Response(JSON.stringify({ status: "UP" }), { status: 200 });

afterEach(() => vi.unstubAllGlobals());

describe("GET /bff/status", () => {
  it("reports every service UP when all answer", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => up()));
    const res = await request(app()).get("/bff/status");
    expect(res.status).toBe(200);
    expect(res.body.services).toEqual({ auth: "UP", catalog: "UP", cart: "UP", order: "UP", payment: "UP" });
  });

  it("reports only the failing service DOWN", async () => {
    vi.stubGlobal("fetch", vi.fn(async (url: string) => (url.startsWith("http://cart") ? Promise.reject(new Error("refused")) : up())));
    const res = await request(app()).get("/bff/status");
    expect(res.body.services.cart).toBe("DOWN");
    expect(res.body.services.auth).toBe("UP");
  });

  it("reports DOWN on a non-200 answer", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response("boom", { status: 503 })));
    const res = await request(app()).get("/bff/status");
    expect(Object.values(res.body.services)).toEqual(Array(5).fill("DOWN"));
  });

  it("reports DOWN when a service is too slow", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((_url: string, init: RequestInit) => new Promise((_resolve, reject) => {
        init.signal?.addEventListener("abort", () => reject(new Error("timeout")));
      })),
    );
    const res = await request(app()).get("/bff/status");
    expect(Object.values(res.body.services)).toEqual(Array(5).fill("DOWN"));
  });
});

describe("other routes", () => {
  it("answers its own /health", async () => {
    const res = await request(app()).get("/health");
    expect(res.body).toEqual({ service: "bff", status: "UP" });
  });

  it("returns an RFC 7807 problem for unknown paths", async () => {
    const res = await request(app()).get("/nope");
    expect(res.status).toBe(404);
    expect(res.headers["content-type"]).toContain("application/problem+json");
  });
});

describe("loadConfig", () => {
  it("fails fast when a service URL is missing", () => {
    expect(() => loadConfig({ AUTH_URL: "http://auth" })).toThrow(/CATALOG_URL/);
  });
});
