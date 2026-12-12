import express, { type NextFunction, type Request, type Response } from "express";
import { AuthClient, UpstreamError } from "./authClient.js";
import { CatalogClient } from "./catalogClient.js";
import type { Config } from "./config.js";
import { csrfGuard } from "./middleware/csrf.js";
import { requireSession } from "./middleware/session.js";
import { sendProblem } from "./problem.js";
import { adminRoutes } from "./routes/admin.js";
import { authRoutes } from "./routes/auth.js";
import { catalogRoutes } from "./routes/catalog.js";
import { SessionStore } from "./session/store.js";
import { getStatus } from "./status.js";

export interface Deps {
  now?: () => number; // injectable clock, for tests
  store?: SessionStore;
}

export function createApp(config: Config, deps: Deps = {}) {
  const now = deps.now ?? Date.now;
  const store = deps.store ?? new SessionStore(config.sessionIdleMs, config.sessionAbsoluteMs, now);
  const auth = new AuthClient(config);
  const catalog = new CatalogClient(config);
  const session = requireSession(config, store, auth, now);

  const app = express();
  app.disable("x-powered-by");
  // One proxy (Nginx) sits in front: trust its X-Forwarded-For so req.ip is the real client (rate limiting).
  app.set("trust proxy", 1);

  app.get("/health", (_req, res) => {
    res.json({ service: "bff", status: "UP" });
  });

  app.get("/bff/status", async (_req, res) => {
    res.json({ services: await getStatus(config) });
  });

  // Everything under /bff/auth and /bff/admin: no caching, JSON bodies, CSRF guard, then the routes.
  for (const prefix of ["/bff/auth", "/bff/admin"]) {
    app.use(prefix, (_req, res, next) => {
      res.setHeader("Cache-Control", "no-store");
      next();
    });
  }
  app.use(["/bff/auth", "/bff/admin"], csrfGuard(config), express.json({ limit: "10kb" }));
  app.use("/bff/auth", authRoutes(config, store, auth, session, now));
  app.use("/bff/admin", adminRoutes(auth, catalog, session));

  // Public catalog reads: no session, no CSRF guard (GET only). The BFF sends no token to Catalog for these.
  app.use("/bff/catalog", catalogRoutes(catalog));

  // RFC 7807 problem details for unknown routes and unexpected errors.
  app.use((_req, res) => {
    res.status(404).type("application/problem+json").json({ type: "about:blank", title: "Not Found", status: 404 });
  });
  app.use((err: unknown, _req: Request, res: Response, _next: NextFunction) => {
    if (err instanceof UpstreamError) return sendProblem(res, 502, "Bad Gateway", `${err.service} service unavailable`);
    // Client errors raised by the JSON parser (malformed or too large body).
    const status = (err as { status?: unknown }).status;
    if (typeof status === "number" && status >= 400 && status < 500) {
      return sendProblem(res, status, status === 413 ? "Payload Too Large" : "Bad Request", "Invalid request body");
    }
    console.error(err);
    res
      .status(500)
      .type("application/problem+json")
      .json({ type: "about:blank", title: "Internal Server Error", status: 500 });
  });

  return app;
}
