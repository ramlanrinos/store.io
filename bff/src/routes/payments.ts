import { Router, type RequestHandler } from "express";
import type { PaymentClient } from "../catalogClient.js";
import { requireRole } from "../middleware/session.js";
import { relay } from "../relay.js";
import { requireNumericId } from "./catalogShared.js";

// A customer's own payments (ADR-0009): one payment and its transaction history. Same rules as the order routes:
// session and CUSTOMER role here, the token checked again in Payment, which also checks that the payment is the
// customer's own. The BFF only forwards.
export function paymentRoutes(payments: PaymentClient, requireSession: RequestHandler): Router {
  const router = Router();
  router.use(requireSession, requireRole("CUSTOMER"));
  router.param("id", requireNumericId);

  router.get("/:id", async (req, res) => {
    const reply = await payments.request("GET", `/api/v1/payments/${req.params.id}`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  router.get("/:id/transactions", async (req, res) => {
    const reply = await payments.request("GET", `/api/v1/payments/${req.params.id}/transactions`, {
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  return router;
}
