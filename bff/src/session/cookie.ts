import type { Request, Response } from "express";
import type { Config } from "../config.js";

export const COOKIE_NAME = "sid";

// Reads the session id from the Cookie header. Small enough to do by hand, so no cookie library.
export function readSessionId(req: Request): string | undefined {
  const header = req.headers.cookie;
  if (!header) return undefined;
  for (const part of header.split(";")) {
    const [name, ...rest] = part.trim().split("=");
    if (name === COOKIE_NAME) return rest.join("=") || undefined;
  }
  return undefined;
}

// HttpOnly: JavaScript cannot read it (XSS cannot steal it). SameSite=Lax: not sent on cross-site POSTs.
// No Max-Age: it is a browser-session cookie; the real lifetime is enforced by the store.
function attributes(config: Config): string {
  return `Path=/; HttpOnly; SameSite=Lax${config.cookieSecure ? "; Secure" : ""}`;
}

export function setSessionCookie(res: Response, config: Config, id: string): void {
  res.append("Set-Cookie", `${COOKIE_NAME}=${id}; ${attributes(config)}`);
}

export function clearSessionCookie(res: Response, config: Config): void {
  res.append("Set-Cookie", `${COOKIE_NAME}=; ${attributes(config)}; Max-Age=0`);
}
