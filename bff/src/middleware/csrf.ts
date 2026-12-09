import type { NextFunction, Request, Response } from "express";
import type { Config } from "../config.js";
import { sendProblem } from "../problem.js";

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

// Second CSRF layer after SameSite=Lax (ADR-0006). A state-changing request must
//  1. carry an Origin header equal to our public origin (browsers set Origin on cross-site POSTs and
//     page scripts cannot forge it), and
//  2. be JSON, because a plain HTML form cannot send application/json.
export function csrfGuard(config: Config) {
  return (req: Request, res: Response, next: NextFunction): void => {
    if (SAFE_METHODS.has(req.method)) return next();
    if (req.headers.origin !== config.publicOrigin) {
      return sendProblem(res, 403, "Forbidden", "Request origin not allowed");
    }
    if (!req.is("application/json")) {
      return sendProblem(res, 403, "Forbidden", "Content-Type must be application/json");
    }
    next();
  };
}
