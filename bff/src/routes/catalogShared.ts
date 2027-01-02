import type { NextFunction, Request, Response } from "express";
import { sendProblem } from "../problem.js";

// Query parameters the BFF passes on to Catalog. Anything else is dropped, so a caller cannot add
// parameters of their own. Catalog still validates the values; the BFF only chooses WHICH ones travel.
const PUBLIC_PARAMS = ["q", "categoryId", "minPrice", "maxPrice", "sort", "page", "size"] as const;
const ADMIN_PARAMS = [...PUBLIC_PARAMS, "active"] as const;

export function pickQuery(req: Request, allowed: readonly string[]): URLSearchParams {
  const out = new URLSearchParams();
  for (const name of allowed) {
    const value = req.query[name];
    if (typeof value === "string") out.set(name, value); // a repeated parameter arrives as an array: ignored
  }
  return out;
}

export const publicQuery = (req: Request) => pickQuery(req, PUBLIC_PARAMS);
export const adminQuery = (req: Request) => pickQuery(req, ADMIN_PARAMS);

// A product id must be digits only. This keeps a value like "..%2Fadmin" from changing the path we call.
export function requireNumericId(req: Request, res: Response, next: NextFunction, id: string): void {
  if (!/^\d{1,18}$/.test(id)) return sendProblem(res, 404, "Not Found");
  next();
}

// A user id must be a UUID (Auth's ids). Like the numeric check, this keeps the path we call from being changed.
const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
export const isUuid = (value: string): boolean => UUID.test(value);

export function requireUuid(_req: Request, res: Response, next: NextFunction, id: string): void {
  if (!isUuid(id)) return sendProblem(res, 404, "Not Found");
  next();
}
