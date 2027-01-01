import { UpstreamError } from "./authClient.js";

export interface ServiceReply {
  status: number;
  body: unknown; // parsed JSON, or undefined when the reply has no body (e.g. 204)
}

export interface ServiceRequest {
  query?: URLSearchParams;
  body?: unknown;
  accessToken?: string; // set for calls on behalf of a signed-in user; public calls send no token at all
  idempotencyKey?: string; // the browser's Idempotency-Key, passed on untouched (only checkout uses it)
}

// Thin wrapper for calling one backend service. It does no business logic: it forwards and returns whatever the
// service answered, including the service's own error (problem details) responses. Only "could not reach it",
// "too slow" and "not JSON" become an UpstreamError (502 in the browser).
export class ServiceClient {
  constructor(
    private readonly base: string,
    private readonly name: string,
    private readonly timeoutMs = 5000,
  ) {}

  async request(method: string, path: string, { query, body, accessToken, idempotencyKey }: ServiceRequest = {}): Promise<ServiceReply> {
    const headers: Record<string, string> = {};
    if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
    if (idempotencyKey !== undefined) headers["Idempotency-Key"] = idempotencyKey;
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
      throw new UpstreamError(`${this.name} service unreachable or returned an invalid answer`, this.name);
    }
  }
}
