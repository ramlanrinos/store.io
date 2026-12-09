import { randomBytes } from "node:crypto";

export type Role = "CUSTOMER" | "ADMIN";

export interface Session {
  accessToken: string;
  refreshToken: string;
  accessExpiresAt: number; // epoch ms
  userId: string;
  role: Role;
  createdAt: number;
  lastSeenAt: number;
  // Set while a token refresh is running, so parallel requests share one refresh (see requireSession).
  refreshing?: Promise<void>;
}

export type NewSession = Omit<Session, "createdAt" | "lastSeenAt">;

// In-memory session store (ADR-0006). A restart logs everyone out; Redis replaces this in M7.
// A session ends when it was idle too long (idle timeout) or is too old (absolute timeout).
export class SessionStore {
  private readonly sessions = new Map<string, Session>();

  constructor(
    private readonly idleMs: number,
    private readonly absoluteMs: number,
    private readonly now: () => number = Date.now,
  ) {}

  create(data: NewSession): string {
    // 32 random bytes = 256 bits, from the operating system's secure random source. Not guessable.
    const id = randomBytes(32).toString("base64url");
    const t = this.now();
    this.sessions.set(id, { ...data, createdAt: t, lastSeenAt: t });
    return id;
  }

  get(id: string): Session | undefined {
    const session = this.sessions.get(id);
    if (!session) return undefined;
    const t = this.now();
    if (t - session.lastSeenAt > this.idleMs || t - session.createdAt > this.absoluteMs) {
      this.sessions.delete(id);
      return undefined;
    }
    session.lastSeenAt = t;
    return session;
  }

  delete(id: string): void {
    this.sessions.delete(id);
  }

  // Removes expired sessions that nobody asked for again. Called on a timer from server.ts.
  sweep(): void {
    const t = this.now();
    for (const [id, s] of this.sessions) {
      if (t - s.lastSeenAt > this.idleMs || t - s.createdAt > this.absoluteMs) this.sessions.delete(id);
    }
  }
}
