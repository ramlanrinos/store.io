import { Router } from "express";
import type { AuthClient } from "../authClient.js";
import type { CatalogClient } from "../catalogClient.js";
import { requireRole } from "../middleware/session.js";
import { relay } from "../relay.js";
import { adminQuery, requireNumericId } from "./catalogShared.js";

// Admin routes. The BFF checks the role first; the services check it again on their own (defence in depth).
// Writes already passed the CSRF guard in app.ts (Origin check, JSON only).
export function adminRoutes(
  auth: AuthClient,
  catalog: CatalogClient,
  requireSession: import("express").RequestHandler,
): Router {
  const router = Router();
  router.use(requireSession, requireRole("ADMIN"));
  router.param("id", requireNumericId);

  router.get("/ping", async (req, res) => {
    const reply = await auth.get("/api/v1/admin/ping", req.session!.accessToken);
    res.status(reply.status).json(reply.body);
  });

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
