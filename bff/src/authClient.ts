import type { Config } from "./config.js";

export interface AuthReply {
  status: number;
  body: unknown; // parsed JSON, or undefined when the reply has no body (e.g. 204)
}

// A service could not be reached, timed out or sent an answer that is not JSON. Becomes a 502 in the browser.
export class UpstreamError extends Error {
  constructor(message: string, readonly service: string = "Auth") {
    super(message);
  }
}

// Thin wrapper for calling the Auth service. It does no business logic: it forwards and returns
// whatever Auth answered, including Auth's own error (problem details) responses.
export class AuthClient {
  private readonly base: string;
  constructor(config: Config, private readonly timeoutMs = 5000) {
    this.base = config.services.auth;
  }

  async post(path: string, body: unknown): Promise<AuthReply> {
    return this.call(path, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
  }

  async get(path: string, accessToken: string): Promise<AuthReply> {
    return this.call(path, { headers: { Authorization: `Bearer ${accessToken}` } });
  }

  private async call(path: string, init: RequestInit): Promise<AuthReply> {
    try {
      const res = await fetch(`${this.base}${path}`, { ...init, signal: AbortSignal.timeout(this.timeoutMs) });
      const text = await res.text();
      return { status: res.status, body: text ? JSON.parse(text) : undefined };
    } catch {
      throw new UpstreamError("Auth service unreachable or returned an invalid answer");
    }
  }
}
