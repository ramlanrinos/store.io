import type { Config, ServiceName } from "./config.js";

export type ServiceState = "UP" | "DOWN";

// Calls GET /health on one service. Any failure (network error, timeout, non-200, wrong body) means DOWN.
async function ping(baseUrl: string, timeoutMs: number): Promise<ServiceState> {
  try {
    const res = await fetch(`${baseUrl}/health`, { signal: AbortSignal.timeout(timeoutMs) });
    if (!res.ok) return "DOWN";
    const body = (await res.json()) as { status?: string };
    return body.status === "UP" ? "UP" : "DOWN";
  } catch {
    return "DOWN";
  }
}

// Pings all services in parallel, so one slow service does not delay or break the others.
export async function getStatus(config: Config): Promise<Record<ServiceName, ServiceState>> {
  const names = Object.keys(config.services) as ServiceName[];
  const states = await Promise.all(names.map((n) => ping(config.services[n], config.timeoutMs)));
  return Object.fromEntries(names.map((n, i) => [n, states[i]])) as Record<ServiceName, ServiceState>;
}
