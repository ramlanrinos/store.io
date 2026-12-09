import { Router } from "express";
import type { AuthClient } from "../authClient.js";
import { requireRole } from "../middleware/session.js";

// Admin routes. The BFF checks the role first; Auth checks it again on its own (defence in depth).
export function adminRoutes(auth: AuthClient, requireSession: import("express").RequestHandler): Router {
  const router = Router();
  router.use(requireSession, requireRole("ADMIN"));

  router.get("/ping", async (req, res) => {
    const reply = await auth.get("/api/v1/admin/ping", req.session!.accessToken);
    res.status(reply.status).json(reply.body);
  });

  return router;
}
