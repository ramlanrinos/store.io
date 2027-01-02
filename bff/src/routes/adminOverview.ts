import { Router } from "express";
import { AuthAdminClient, CatalogClient, OrderClient } from "../catalogClient.js";
import type { Config } from "../config.js";
import { relay } from "../relay.js";
import { sendProblem } from "../problem.js";
import type { ServiceReply } from "../serviceClient.js";
import { isUuid, pickQuery } from "./catalogShared.js";

// Routes that combine several services: the dashboard and the audit log. They shape and merge answers, nothing more.
// What counts as revenue, who is a customer and what a low-stock product is are decided by the services.

// A part of the dashboard, or one audit source, is asked with this short timeout so a slow service cannot hold the page.
export const OVERVIEW_TIMEOUT_MS = 2000;

type Part<T> = { status: "OK"; data: T } | { status: "UNAVAILABLE" };
const UNAVAILABLE = { status: "UNAVAILABLE" } as const;

// Runs one call. A service that cannot be reached, is too slow, answers 5xx or refuses the token is UNAVAILABLE.
// A 400 is the caller's mistake (for example a bad period) and is handed back to be relayed.
async function settle<T>(
  call: () => Promise<ServiceReply>,
  shape: (body: unknown) => T,
): Promise<{ part: Part<T>; badRequest?: ServiceReply }> {
  try {
    const reply = await call();
    if (reply.status === 400) return { part: UNAVAILABLE, badRequest: reply };
    if (reply.status !== 200) return { part: UNAVAILABLE };
    return { part: { status: "OK", data: shape(reply.body) } };
  } catch {
    return { part: UNAVAILABLE };
  }
}

const passThrough = (body: unknown) => body;

// The low-stock count is the total of a one-row page, so no product rows travel.
function lowStockCount(body: unknown): { count: number } {
  const total = (body as { totalElements?: unknown } | undefined)?.totalElements;
  if (typeof total !== "number") throw new Error("no total");
  return { count: total };
}

const DASHBOARD_ORDER_PARAMS = ["period"] as const;
const DASHBOARD_STOCK_PARAMS = ["threshold"] as const;
const LOW_STOCK_PARAMS = ["threshold", "page", "size"] as const;

// The audit log is three logs (ADR-0010). Each service returns its own newest entries; the BFF merges them by time.
const AUDIT_SOURCES = [
  { service: "auth", rank: 0 },
  { service: "order", rank: 1 },
  { service: "catalog", rank: 2 },
] as const;
type AuditService = (typeof AUDIT_SOURCES)[number]["service"];
const AUDIT_WINDOW = 100; // the newest entries per service that one request may reach: (page + 1) * size
const AUDIT_MAX_SIZE = 50;

interface AuditEntry {
  service: AuditService;
  id: number;
  createdAt: string;
  [key: string]: unknown;
}

function integer(value: unknown, fallback: number, min: number, max: number): number | undefined {
  if (value === undefined) return fallback;
  if (typeof value !== "string" || !/^\d{1,6}$/.test(value)) return undefined;
  const n = Number(value);
  return n >= min && n <= max ? n : undefined;
}

export function overviewRoutes(config: Config): Router {
  const router = Router();
  // Same base URLs as elsewhere, but a short timeout: the page must answer quickly even if a service is slow.
  const auth = new AuthAdminClient(config, OVERVIEW_TIMEOUT_MS);
  const catalog = new CatalogClient(config, OVERVIEW_TIMEOUT_MS);
  const orders = new OrderClient(config, OVERVIEW_TIMEOUT_MS);

  // Low-stock list on its own (the dashboard only shows the count).
  router.get("/low-stock", async (req, res) => {
    const reply = await catalog.request("GET", "/api/v1/admin/products/low-stock", {
      query: pickQuery(req, LOW_STOCK_PARAMS),
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  // One answer from three services, asked at the same time. A part that cannot answer is marked UNAVAILABLE and the
  // others still show.
  router.get("/dashboard", async (req, res) => {
    const token = req.session!.accessToken;
    const [order, customers, lowStock] = await Promise.all([
      settle(
        () => orders.request("GET", "/api/v1/admin/orders/summary", { query: pickQuery(req, DASHBOARD_ORDER_PARAMS), accessToken: token }),
        passThrough,
      ),
      settle(() => auth.request("GET", "/api/v1/admin/users/summary", { accessToken: token }), passThrough),
      settle(
        () => {
          const query = pickQuery(req, DASHBOARD_STOCK_PARAMS);
          query.set("size", "1");
          return catalog.request("GET", "/api/v1/admin/products/low-stock", { query, accessToken: token });
        },
        lowStockCount,
      ),
    ]);
    const bad = order.badRequest ?? customers.badRequest ?? lowStock.badRequest;
    if (bad) return relay(res, bad.status, bad.body);
    res.json({ orders: order.part, customers: customers.part, lowStock: lowStock.part });
  });

  // The newest entries of the three audit logs, merged by time, each marked with its service.
  router.get("/audit", async (req, res) => {
    const size = integer(req.query.size, 20, 1, AUDIT_MAX_SIZE);
    const page = integer(req.query.page, 0, 0, AUDIT_WINDOW);
    if (size === undefined || page === undefined) return sendProblem(res, 400, "Bad Request", "Invalid page or size");
    if ((page + 1) * size > AUDIT_WINDOW) {
      return sendProblem(res, 400, "Bad Request", `The audit page reaches only the newest ${AUDIT_WINDOW} entries`);
    }
    const { service, actor, action } = req.query;
    if (service !== undefined && !AUDIT_SOURCES.some((s) => s.service === service)) {
      return sendProblem(res, 400, "Bad Request", "service must be auth, order or catalog");
    }
    if (actor !== undefined && (typeof actor !== "string" || !isUuid(actor))) {
      return sendProblem(res, 400, "Bad Request", "actor must be a user id");
    }
    if (action !== undefined && (typeof action !== "string" || !/^[A-Z_]{1,40}$/.test(action))) {
      return sendProblem(res, 400, "Bad Request", "Invalid action");
    }

    const query = new URLSearchParams({ page: "0", size: String((page + 1) * size) });
    if (typeof actor === "string") query.set("actor", actor);
    if (typeof action === "string") query.set("action", action);
    const clients = { auth, order: orders, catalog } as const;
    const token = req.session!.accessToken;

    const results = await Promise.all(
      AUDIT_SOURCES.map(async (source) => {
        if (service !== undefined && service !== source.service) return { source, state: "SKIPPED" as const };
        try {
          const reply = await clients[source.service].request("GET", "/api/v1/admin/audit", { query, accessToken: token });
          // Each service knows only its own actions: a 400 for the action filter means "none from this service".
          if (reply.status === 400) return { source, state: "REFUSED" as const };
          if (reply.status !== 200) return { source, state: "UNAVAILABLE" as const };
          return { source, state: "OK" as const, entries: entriesOf(reply.body, source.service) };
        } catch {
          return { source, state: "UNAVAILABLE" as const }; // unreachable, too slow or not JSON
        }
      }),
    );

    const answered = results.filter((r) => r.state === "OK").length;
    const refused = results.filter((r) => r.state === "REFUSED").length;
    if (answered === 0 && refused > 0) return sendProblem(res, 400, "Bad Request", "Unknown action");

    const rank = Object.fromEntries(AUDIT_SOURCES.map((s) => [s.service, s.rank]));
    const merged = results
      .flatMap((r) => (r.state === "OK" ? r.entries : []))
      .sort(
        (a, b) =>
          Date.parse(b.createdAt) - Date.parse(a.createdAt) ||
          rank[a.service]! - rank[b.service]! ||
          b.id - a.id,
      );
    res.json({
      items: merged.slice(page * size, (page + 1) * size),
      page,
      size,
      services: Object.fromEntries(
        results.map((r) => [r.source.service, r.state === "REFUSED" ? "OK" : r.state]),
      ),
    });
  });

  return router;
}

// Auth answers with "items", Order and Catalog with "content". Entries without a usable time or id are dropped.
function entriesOf(body: unknown, service: AuditService): AuditEntry[] {
  const b = body as { items?: unknown; content?: unknown } | undefined;
  const list = Array.isArray(b?.items) ? b.items : Array.isArray(b?.content) ? b.content : [];
  return list
    .filter((e): e is Record<string, unknown> => typeof e === "object" && e !== null)
    .filter((e) => typeof e.createdAt === "string" && !Number.isNaN(Date.parse(e.createdAt)) && typeof e.id === "number")
    .map((e) => ({ ...e, service }) as AuditEntry);
}
