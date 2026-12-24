import { Router, type RequestHandler } from "express";
import type { OrderClient } from "../catalogClient.js";
import { requireRole } from "../middleware/session.js";
import { relay } from "../relay.js";
import { pickQuery, requireNumericId } from "./catalogShared.js";

// Only these query parameters travel to Order. Order validates the values.
const ORDER_PARAMS = ["page", "size"] as const;

// Checkout and the signed-in customer's orders (ADR-0008). Same rules as the cart routes: session and CUSTOMER role
// here, the token checked again in Order, no customer id from the browser. The items of an order come from the
// cart inside the services, so checkout only sends the delivery address. The BFF only forwards.
export function orderRoutes(orders: OrderClient, requireSession: RequestHandler): Router {
  const router = Router();
  router.use(requireSession, requireRole("CUSTOMER"));
  router.param("id", requireNumericId);

  router.post("/", async (req, res) => {
    const reply = await orders.request("POST", "/api/v1/orders", {
      body: req.body,
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.get("/", async (req, res) => {
    const reply = await orders.request("GET", "/api/v1/orders", {
      query: pickQuery(req, ORDER_PARAMS),
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.get("/:id", async (req, res) => {
    const reply = await orders.request("GET", `/api/v1/orders/${req.params.id}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.post("/:id/cancel", async (req, res) => {
    const reply = await orders.request("POST", `/api/v1/orders/${req.params.id}/cancel`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  return router;
}
