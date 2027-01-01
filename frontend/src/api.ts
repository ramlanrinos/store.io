// All calls go to the BFF on the same origin (Vite proxy in dev, Nginx in Compose). The browser holds only the
// HttpOnly session cookie; it never sees a token.

export interface Problem {
  title?: string;
  detail?: string;
  status?: number;
  errors?: { field?: string; message?: string }[];
}

export class ApiError extends Error {
  constructor(public status: number, public problem: Problem) {
    super(problem.detail ?? problem.title ?? `Request failed (${status})`);
  }
}

// Every request that is not a GET is sent as JSON, even when the body is empty ({}): the BFF rejects other content
// types on POST, PUT and DELETE (CSRF guard, ADR-0006).
// `signal` lets a caller cancel a request that is no longer needed (for example the user changed the filter).
export async function api<T = unknown>(
  path: string,
  init: { method?: "GET" | "POST" | "PUT" | "DELETE"; body?: unknown; signal?: AbortSignal; headers?: Record<string, string> } = {},
): Promise<T> {
  const method = init.method ?? "GET";
  const writes = method !== "GET";
  const res = await fetch(path, {
    method,
    credentials: "same-origin",
    headers: writes || init.headers ? { ...(writes ? { "Content-Type": "application/json" } : {}), ...init.headers } : undefined,
    body: writes ? JSON.stringify(init.body ?? {}) : undefined,
    signal: init.signal,
  });
  if (!res.ok) {
    let problem: Problem = {};
    try {
      problem = (await res.json()) as Problem;
    } catch {
      // not JSON (for example a proxy error page): keep an empty problem
    }
    throw new ApiError(res.status, problem);
  }
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

// Turns an error into a message for the user.
export function describeError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 429) return "Too many attempts. Please wait a minute and try again.";
    if (err.status === 401) return "Wrong email or password.";
    if (err.status === 409) return "An account with this email already exists.";
    if (err.problem.errors?.length) return err.problem.errors.map((e) => e.message).filter(Boolean).join(" ");
    if (err.status >= 500) return "The server is not available. Please try again later.";
    return err.message;
  }
  return "Could not reach the server. Please try again later.";
}
