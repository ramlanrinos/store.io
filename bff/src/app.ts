import express, { type NextFunction, type Request, type Response } from "express";
import type { Config } from "./config.js";
import { getStatus } from "./status.js";

export function createApp(config: Config) {
  const app = express();

  app.get("/health", (_req, res) => {
    res.json({ service: "bff", status: "UP" });
  });

  app.get("/bff/status", async (_req, res) => {
    res.json({ services: await getStatus(config) });
  });

  // RFC 7807 problem details for unknown routes and unexpected errors.
  app.use((_req, res) => {
    res.status(404).type("application/problem+json").json({ type: "about:blank", title: "Not Found", status: 404 });
  });
  app.use((err: unknown, _req: Request, res: Response, _next: NextFunction) => {
    console.error(err);
    res
      .status(500)
      .type("application/problem+json")
      .json({ type: "about:blank", title: "Internal Server Error", status: 500 });
  });

  return app;
}
