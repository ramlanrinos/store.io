import type { NextFunction, Request, Response } from "express";
import { sendProblem } from "../problem.js";

// Fixed-window limiter per client IP: at most `max` requests per `windowMs`. In memory, like the sessions.
export function rateLimit(max: number, windowMs: number, now: () => number = Date.now) {
  const hits = new Map<string, { count: number; windowEnd: number }>();
  return (req: Request, res: Response, next: NextFunction): void => {
    const t = now();
    if (hits.size > 10_000) {
      for (const [ip, h] of hits) if (h.windowEnd <= t) hits.delete(ip);
    }
    const key = req.ip ?? "unknown";
    let entry = hits.get(key);
    if (!entry || entry.windowEnd <= t) {
      entry = { count: 0, windowEnd: t + windowMs };
      hits.set(key, entry);
    }
    entry.count++;
    if (entry.count > max) {
      res.setHeader("Retry-After", Math.ceil((entry.windowEnd - t) / 1000));
      return sendProblem(res, 429, "Too Many Requests", "Try again later");
    }
    next();
  };
}
