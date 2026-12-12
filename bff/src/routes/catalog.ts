import { Router } from "express";
import type { CatalogClient } from "../catalogClient.js";
import { relay } from "../relay.js";
import { publicQuery, requireNumericId } from "./catalogShared.js";

// Public catalog reads (ADR-0007). Anyone may call these, so no session is needed and no token is sent.
export function catalogRoutes(catalog: CatalogClient): Router {
  const router = Router();
  router.param("id", requireNumericId);

  router.get("/categories", async (_req, res) => {
    const reply = await catalog.request("GET", "/api/v1/categories");
    relay(res, reply.status, reply.body);
  });

  router.get("/products", async (req, res) => {
    const reply = await catalog.request("GET", "/api/v1/products", { query: publicQuery(req) });
    relay(res, reply.status, reply.body);
  });

  router.get("/products/:id", async (req, res) => {
    const reply = await catalog.request("GET", `/api/v1/products/${req.params.id}`);
    relay(res, reply.status, reply.body);
  });

  return router;
}
