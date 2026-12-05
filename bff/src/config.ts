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
  };
}
