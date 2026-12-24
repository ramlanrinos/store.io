import { Router, type RequestHandler } from "express";
import type { CartClient } from "../catalogClient.js";
import { requireRole } from "../middleware/session.js";
import { relay } from "../relay.js";
import { requireNumericId } from "./catalogShared.js";

// The signed-in customer's cart (ADR-0008). The BFF checks the session and the CUSTOMER role first; Cart checks
// the token again on its own (defence in depth). The cart's owner is the token's subject, so nothing in the request
// can name another customer. Non-GET calls already passed the CSRF guard in app.ts (Origin check, JSON only).
// The BFF only forwards: quantities, limits, prices and totals are Cart's business.
export function cartRoutes(cart: CartClient, requireSession: RequestHandler): Router {
  const router = Router();
  router.use(requireSession, requireRole("CUSTOMER"));
  router.param("productId", requireNumericId);

  router.get("/", async (req, res) => {
    const reply = await cart.request("GET", "/api/v1/cart", { accessToken: req.session!.accessToken });
    relay(res, reply.status, reply.body);
  });

  router.post("/items", async (req, res) => {
    const reply = await cart.request("POST", "/api/v1/cart/items", {
      body: req.body,
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.put("/items/:productId", async (req, res) => {
    const reply = await cart.request("PUT", `/api/v1/cart/items/${req.params.productId}`, {
      body: req.body,
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.delete("/items/:productId", async (req, res) => {
    const reply = await cart.request("DELETE", `/api/v1/cart/items/${req.params.productId}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.delete("/", async (req, res) => {
    const reply = await cart.request("DELETE", "/api/v1/cart", { accessToken: req.session!.accessToken });
    relay(res, reply.status, reply.body);
  });

  return router;
}
