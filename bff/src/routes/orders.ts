import { Router, type RequestHandler } from "express";
import type { OrderClient } from "../catalogClient.js";
import { requireRole } from "../middleware/session.js";
import { sendProblem } from "../problem.js";
import { relay } from "../relay.js";
import { pickQuery, requireNumericId } from "./catalogShared.js";

// Only these query parameters travel to Order. Order validates the values.
const ORDER_PARAMS = ["page", "size"] as const;

// The demo payment outcomes a customer may ask for (ADR-0009). Order checks them again.
const SCENARIOS = ["SUCCESS", "DECLINED", "DELAYED"];

// Checkout, paying and the signed-in customer's orders (ADR-0008, ADR-0009). Same rules as the cart routes: session and CUSTOMER role
// here, the token checked again in Order, no customer id from the browser. The items of an order come from the
// cart inside the services, so checkout only sends the delivery address. The BFF only forwards.
export function orderRoutes(orders: OrderClient, requireSession: RequestHandler): Router {
  const router = Router();
  router.use(requireSession, requireRole("CUSTOMER"));
  router.param("id", requireNumericId);

  // Checkout is idempotent (ADR-0009): the browser's Idempotency-Key travels on untouched, and Order decides what it
  // means (missing or malformed is a 400 there). It is the only route that passes this header.
  router.post("/", async (req, res) => {
    const key = req.header("Idempotency-Key"); // a repeated header arrives joined with a comma, which Order refuses
    const reply = await orders.request("POST", "/api/v1/orders", {
      body: req.body,
      accessToken: req.session!.accessToken,
      idempotencyKey: key,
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

  // One payment attempt. Only the scenario travels on: Order builds the idempotency key and takes the amount
  // from its own stored total, so nothing else from the browser is trusted.
  router.post("/:id/pay", async (req, res) => {
    const scenario = (req.body as { scenario?: unknown } | undefined)?.scenario;
    if (typeof scenario !== "string" || !SCENARIOS.includes(scenario)) {
      return sendProblem(res, 400, "Bad Request", `scenario must be one of ${SCENARIOS.join(", ")}`);
    }
    const reply = await orders.request("POST", `/api/v1/orders/${req.params.id}/pay`, {
      body: { scenario },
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
