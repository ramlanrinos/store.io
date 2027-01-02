import { Router } from "express";
import type { AuthAdminClient } from "../catalogClient.js";
import { relay } from "../relay.js";
import { pickQuery, requireUuid } from "./catalogShared.js";

// Only these query parameters travel to Auth. Auth validates the values.
const USER_PARAMS = ["role", "status", "page", "size"] as const;

// Account management (ADR-0010). The admin guard is on the parent router. The BFF only forwards with the admin's own
// token: who may be locked (not yourself, not another admin) is Auth's rule, not ours.
export function adminUserRoutes(auth: AuthAdminClient): Router {
  const router = Router();
  router.param("id", requireUuid);

  router.get("/", async (req, res) => {
    const reply = await auth.request("GET", "/api/v1/admin/users", {
      query: pickQuery(req, USER_PARAMS),
      accessToken: req.session!.accessToken,
    });
    relay(res, reply.status, reply.body);
  });

  for (const action of ["lock", "unlock"] as const) {
    router.post(`/:id/${action}`, async (req, res) => {
      const reply = await auth.request("POST", `/api/v1/admin/users/${req.params.id}/${action}`, {
        accessToken: req.session!.accessToken,
      });
      relay(res, reply.status, reply.body);
    });
  }

  return router;
}
