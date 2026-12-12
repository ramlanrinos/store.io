import type { Config } from "./config.js";
import { UpstreamError } from "./authClient.js";

export interface CatalogReply {
  status: number;
  body: unknown; // parsed JSON, or undefined when the reply has no body (e.g. 204)
}

export interface CatalogRequest {
  query?: URLSearchParams;
  body?: unknown;
  accessToken?: string; // set for admin calls; public calls send no token at all
}

// Thin wrapper for calling the Catalog service. Like AuthClient it does no business logic: it forwards
// and returns whatever Catalog answered, including Catalog's own error (problem details) responses.
export class CatalogClient {
  private readonly base: string;
  constructor(config: Config, private readonly timeoutMs = 5000) {
    this.base = config.services.catalog;
  }

  async request(method: string, path: string, { query, body, accessToken }: CatalogRequest = {}): Promise<CatalogReply> {
    const headers: Record<string, string> = {};
    if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const qs = query && query.size > 0 ? `?${query.toString()}` : "";
    try {
      const res = await fetch(`${this.base}${path}${qs}`, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(this.timeoutMs),
      });
      const text = await res.text();
      return { status: res.status, body: text ? JSON.parse(text) : undefined };
    } catch {
      throw new UpstreamError("Catalog service unreachable or returned an invalid answer", "Catalog");
    }
  }
}
