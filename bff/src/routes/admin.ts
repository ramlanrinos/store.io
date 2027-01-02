import { Router } from "express";
import type { AuthClient } from "../authClient.js";
import type { AuthAdminClient, CatalogClient, OrderClient } from "../catalogClient.js";
import type { Config } from "../config.js";
import { requireRole } from "../middleware/session.js";
import { relay } from "../relay.js";
import { adminOrderRoutes } from "./adminOrders.js";
import { overviewRoutes } from "./adminOverview.js";
import { adminUserRoutes } from "./adminUsers.js";
import { adminQuery, requireNumericId } from "./catalogShared.js";

export interface AdminDeps {
  config: Config;
  auth: AuthClient;
  authAdmin: AuthAdminClient;
  catalog: CatalogClient;
  orders: OrderClient;
}

// Admin routes. The BFF checks the role first; the services check it again on their own (defence in depth).
// There is ONE guard, here, for every admin route below, including the sub-routers: none of them repeats it.
// Writes already passed the CSRF guard in app.ts (Origin check, JSON only).
export function adminRoutes(
  { config, auth, authAdmin, catalog, orders }: AdminDeps,
  requireSession: import("express").RequestHandler,
): Router {
  const router = Router();
  router.use(requireSession, requireRole("ADMIN"));
  router.param("id", requireNumericId);

  router.get("/ping", async (req, res) => {
    const reply = await auth.get("/api/v1/admin/ping", req.session!.accessToken);
    res.status(reply.status).json(reply.body);
  });

  // Accounts, orders, the dashboard, low stock and the audit log (ADR-0010).
  router.use("/users", adminUserRoutes(authAdmin));
  router.use("/orders", adminOrderRoutes(orders));
  router.use(overviewRoutes(config));

  // Product management: forwarded to Catalog with the session's access token. The token never reaches the browser.
  router.get("/products", async (req, res) => {
    const reply = await catalog.request("GET", "/api/v1/admin/products", {
      query: adminQuery(req),
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.get("/products/:id", async (req, res) => {
    const reply = await catalog.request("GET", `/api/v1/admin/products/${req.params.id}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.post("/products", async (req, res) => {
    const reply = await catalog.request("POST", "/api/v1/admin/products", {
      body: req.body,
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.put("/products/:id", async (req, res) => {
    const reply = await catalog.request("PUT", `/api/v1/admin/products/${req.params.id}`, {
      body: req.body,
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.delete("/products/:id", async (req, res) => {
    const reply = await catalog.request("DELETE", `/api/v1/admin/products/${req.params.id}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.post("/products/:id/restore", async (req, res) => {
    const reply = await catalog.request("POST", `/api/v1/admin/products/${req.params.id}/restore`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  return router;
}
