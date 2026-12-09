import { Router } from "express";
import type { AuthClient } from "../authClient.js";
import type { Config } from "../config.js";
import { rateLimit } from "../middleware/rateLimit.js";
import { sendProblem } from "../problem.js";
import { clearSessionCookie, readSessionId, setSessionCookie } from "../session/cookie.js";
import type { Role, SessionStore } from "../session/store.js";

interface TokenReply {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

// Sends Auth's answer (status and problem details) on to the browser unchanged.
function relay(res: import("express").Response, status: number, body: unknown): void {
  if (body === undefined) {
    res.status(status).end();
    return;
  }
  res.status(status).type(status >= 400 ? "application/problem+json" : "application/json").json(body);
}

export function authRoutes(
  config: Config,
  store: SessionStore,
  auth: AuthClient,
  requireSession: import("express").RequestHandler,
  now: () => number,
): Router {
  const router = Router();
  const limit = rateLimit(config.rateLimitMax, 60_000, now);

  router.post("/register", limit, async (req, res) => {
    const { email, password } = req.body ?? {};
    const reply = await auth.post("/api/v1/auth/register", { email, password });
    relay(res, reply.status, reply.body);
  });

  router.post("/login", limit, async (req, res) => {
    const { email, password } = req.body ?? {};
    const reply = await auth.post("/api/v1/auth/login", { email, password });
    if (reply.status !== 200) return relay(res, reply.status, reply.body);

    const tokens = reply.body as TokenReply;
    // Ask Auth who this token belongs to, instead of decoding the JWT in the BFF.
    const me = await auth.get("/api/v1/auth/me", tokens.accessToken);
    if (me.status !== 200) return sendProblem(res, 502, "Bad Gateway", "Could not load the account");
    const { id, role } = me.body as { id: string; role: Role };

    // Always a fresh id after login, and drop any old session of this browser (no session fixation).
    const oldId = readSessionId(req);
    if (oldId) store.delete(oldId);
    const sessionId = store.create({
      accessToken: tokens.accessToken,
      refreshToken: tokens.refreshToken,
      accessExpiresAt: now() + tokens.expiresIn * 1000,
      userId: id,
      role,
    });
    setSessionCookie(res, config, sessionId);
    res.json({ id, role }); // never the tokens
  });

  router.get("/me", requireSession, (req, res) => {
    res.json({ id: req.session!.userId, role: req.session!.role });
  });

  router.post("/logout", async (req, res) => {
    const id = readSessionId(req);
    const session = id ? store.get(id) : undefined;
    if (id && session) {
      try {
        await auth.post("/api/v1/auth/logout", { refreshToken: session.refreshToken });
      } catch {
        // Auth is down: still end the browser session. The refresh token expires by itself in 7 days.
      }
      store.delete(id);
    }
    clearSessionCookie(res, config);
    res.status(204).end();
  });

  return router;
}
