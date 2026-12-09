import type { Response } from "express";

// RFC 7807 problem details, the same format the Spring services use.
export function sendProblem(res: Response, status: number, title: string, detail?: string): void {
  res
    .status(status)
    .type("application/problem+json")
    .json({ type: "about:blank", title, status, ...(detail ? { detail } : {}) });
}
