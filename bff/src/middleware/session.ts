import type { NextFunction, Request, Response } from "express";
import type { AuthClient } from "../authClient.js";
import { UpstreamError } from "../authClient.js";
import type { Config } from "../config.js";
import { clearSessionCookie, readSessionId } from "../session/cookie.js";
import type { Role, Session, SessionStore } from "../session/store.js";
import { sendProblem } from "../problem.js";

// Refresh the access token when it expires in less than this many ms.
const REFRESH_MARGIN_MS = 60_000;

declare module "express-serve-static-core" {
  interface Request {
    sessionId?: string;
    session?: Session;
  }
}

interface TokenReply {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

// Loads the session from the cookie (401 if none) and keeps its access token fresh.
export function requireSession(config: Config, store: SessionStore, auth: AuthClient, now: () => number = Date.now) {
  async function refresh(id: string, session: Session): Promise<boolean> {
    const reply = await auth.post("/api/v1/auth/refresh", { refreshToken: session.refreshToken });
    if (reply.status === 200) {
      const t = reply.body as TokenReply;
      session.accessToken = t.accessToken;
      session.refreshToken = t.refreshToken;
      session.accessExpiresAt = now() + t.expiresIn * 1000;
      return true;
    }
    if (reply.status === 401) {
      store.delete(id);
      return false;
    }
    throw new UpstreamError("Token refresh failed");
  }

  return async (req: Request, res: Response, next: NextFunction): Promise<void> => {
    const id = readSessionId(req);
    const session = id ? store.get(id) : undefined;
    if (!id || !session) {
      clearSessionCookie(res, config);
      return sendProblem(res, 401, "Unauthorized", "Not signed in");
    }
    if (session.accessExpiresAt - now() < REFRESH_MARGIN_MS) {
      // Auth rotates refresh tokens and treats a reused one as theft. Two parallel requests must therefore
      // share ONE refresh call, or the second would replay the old token and log the user out everywhere.
      session.refreshing ??= refresh(id, session).then(
        (ok) => {
          session.refreshing = undefined;
          if (!ok) throw new SessionEnded();
        },
        (err) => {
          session.refreshing = undefined;
          throw err;
        },
      );
      try {
        await session.refreshing;
      } catch (err) {
        if (err instanceof SessionEnded) {
          clearSessionCookie(res, config);
          return sendProblem(res, 401, "Unauthorized", "Session expired");
        }
        throw err;
      }
    }
    req.sessionId = id;
    req.session = session;
    next();
  };
}

class SessionEnded extends Error {}

export function requireRole(role: Role) {
  return (req: Request, res: Response, next: NextFunction): void => {
    if (req.session?.role !== role) return sendProblem(res, 403, "Forbidden", "Insufficient role");
    next();
  };
}
