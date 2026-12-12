import type { Response } from "express";

// Sends a service's answer (status and body) on to the browser unchanged. Errors keep the problem+json type.
export function relay(res: Response, status: number, body: unknown): void {
  if (body === undefined) {
    res.status(status).end();
    return;
  }
  res.status(status).type(status >= 400 ? "application/problem+json" : "application/json").json(body);
}
