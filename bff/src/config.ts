// Service names and the environment variable that holds each base URL.
export const SERVICE_ENV = {
  auth: "AUTH_URL",
  catalog: "CATALOG_URL",
  cart: "CART_URL",
  order: "ORDER_URL",
  payment: "PAYMENT_URL",
} as const;

export type ServiceName = keyof typeof SERVICE_ENV;

export interface Config {
  port: number;
  timeoutMs: number;
  services: Record<ServiceName, string>;
  // The one origin the browser uses (Nginx). State-changing requests must come from it (CSRF check, ADR-0006).
  publicOrigin: string;
  // Add the Secure flag to the session cookie. Needs HTTPS, so it stays off until M8.
  cookieSecure: boolean;
  sessionIdleMs: number;
  sessionAbsoluteMs: number;
  // Login and register: max requests per IP per minute.
  rateLimitMax: number;
}

// Fails fast at start-up if a service URL is missing, instead of failing on the first request.
export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const services = {} as Record<ServiceName, string>;
  const missing: string[] = [];
  for (const name of Object.keys(SERVICE_ENV) as ServiceName[]) {
    const value = env[SERVICE_ENV[name]];
    if (value) services[name] = value.replace(/\/+$/, "");
    else missing.push(SERVICE_ENV[name]);
  }
  if (missing.length > 0) {
    throw new Error(`Missing required environment variables: ${missing.join(", ")}`);
  }
  return {
    port: Number(env.PORT ?? 3000),
    timeoutMs: Number(env.PING_TIMEOUT_MS ?? 2000),
    services,
    publicOrigin: (env.PUBLIC_ORIGIN ?? "http://localhost:8080").replace(/\/+$/, ""),
    cookieSecure: env.COOKIE_SECURE === "true",
    sessionIdleMs: Number(env.SESSION_IDLE_MINUTES ?? 30) * 60_000,
    sessionAbsoluteMs: Number(env.SESSION_ABSOLUTE_HOURS ?? 8) * 3_600_000,
    rateLimitMax: Number(env.RATE_LIMIT_MAX ?? 10),
  };
}
