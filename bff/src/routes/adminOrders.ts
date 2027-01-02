import { Router } from "express";
import type { OrderClient } from "../catalogClient.js";
import { relay } from "../relay.js";
import { pickQuery, requireNumericId } from "./catalogShared.js";

// Only these query parameters travel to Order. Order validates the values.
const ORDER_PARAMS = ["status", "customerId", "page", "size"] as const;

// Order management (ADR-0010). The admin guard is on the parent router. Which moves are allowed, and the refund claim,
// are Order's rules: the BFF forwards the request and returns Order's answer, including its 409 and 503.
export function adminOrderRoutes(orders: OrderClient): Router {
  const router = Router();
  router.param("id", requireNumericId);

  router.get("/", async (req, res) => {
    const reply = await orders.request("GET", "/api/v1/admin/orders", {
      query: pickQuery(req, ORDER_PARAMS),
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.get("/:id", async (req, res) => {
    const reply = await orders.request("GET", `/api/v1/admin/orders/${req.params.id}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  for (const action of ["process", "ship", "deliver", "refund"] as const) {
    router.post(`/:id/${action}`, async (req, res) => {
      const reply = await orders.request("POST", `/api/v1/admin/orders/${req.params.id}/${action}`, {
        accessToken: req.session!.accessToken,
      });
      relay(res, reply.status, reply.body);
    });
  }

  return router;
}
