import { api, describeError } from "../api";

// The merged audit log through the BFF (/bff/admin/audit): the three services' logs, newest first. Read-only.
// The BFF reaches only the newest 100 entries per log: (page + 1) * size must stay at or under 100.

export type AuditService = "auth" | "order" | "catalog";
export type ServiceState = "OK" | "UNAVAILABLE" | "SKIPPED";

export interface AuditEntry {
  service: AuditService;
  id: number;
  actorId: string;
  action: string;
  targetType: string;
  targetId: string;
  details: string | null;
  createdAt: string;
}

export interface AuditPage {
  items: AuditEntry[];
  page: number;
  size: number;
  services: Record<AuditService, ServiceState>;
}

export const AUDIT_PAGE_SIZE = 20;
export const AUDIT_WINDOW = 100;

export interface AuditSearch {
  service?: string;
  action?: string;
  actor?: string;
  page: number;
}

export function fetchAudit(search: AuditSearch, signal?: AbortSignal) {
  const query = new URLSearchParams({ page: String(search.page), size: String(AUDIT_PAGE_SIZE) });
  for (const key of ["service", "action", "actor"] as const) {
    const value = search[key];
    if (value) query.set(key, value);
  }
  return api<AuditPage>(`/bff/admin/audit?${query}`, { signal });
}

export const SERVICE_LABEL: Record<AuditService, string> = { auth: "Auth", order: "Order", catalog: "Catalog" };

// The actions each service writes to its log (the services hold the truth; this only fills the filter).
export const ACTIONS: Record<AuditService, string[]> = {
  auth: ["USER_LOCKED", "USER_UNLOCKED"],
  order: ["ORDER_PROCESSED", "ORDER_SHIPPED", "ORDER_DELIVERED", "ORDER_REFUNDED"],
  catalog: ["PRODUCT_CREATED", "PRODUCT_UPDATED", "PRODUCT_DELETED", "PRODUCT_RESTORED"],
};

export const actionsFor = (service: string | undefined): string[] =>
  service && service in ACTIONS ? ACTIONS[service as AuditService] : Object.values(ACTIONS).flat();

// The next page is only reachable while it stays inside the newest-100 window the BFF serves.
export const hasNextPage = (page: AuditPage) =>
  page.items.length === page.size && (page.page + 2) * page.size <= AUDIT_WINDOW;

export const describeAction = (action: string) => action.toLowerCase().replaceAll("_", " ");

export const describeAuditError = (err: unknown) => describeError(err);
