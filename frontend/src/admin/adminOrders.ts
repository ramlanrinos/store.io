import { api, ApiError, describeError } from "../api";
import type { Page } from "../catalog";
import type { Order, OrderStatus } from "../orders";

// Admin order management through the BFF (/bff/admin/orders). Order decides everything: which move is allowed, whether
// a refund is possible and what it costs. The browser only shows the order as sent and draws a button for the one
// step that is valid for the status it sees. If the order changed in the meantime Order answers 409 and the page says so.

export interface AdminOrderRow {
  id: number;
  customerId: string;
  status: OrderStatus;
  total: number; // LKR
  createdAt: string;
}

export interface AdminOrder {
  customerId: string;
  refundInProgress: boolean;
  order: Order;
}

export const ADMIN_ORDERS_PAGE_SIZE = 20;
const BASE = "/bff/admin/orders";

export interface AdminOrderSearch {
  status?: string;
  customerId?: string;
  page: number;
}

export function fetchAdminOrders(search: AdminOrderSearch, signal?: AbortSignal) {
  const query = new URLSearchParams({ page: String(search.page), size: String(ADMIN_ORDERS_PAGE_SIZE) });
  if (search.status) query.set("status", search.status);
  if (search.customerId) query.set("customerId", search.customerId);
  return api<Page<AdminOrderRow>>(`${BASE}?${query}`, { signal });
}

export const fetchAdminOrder = (id: string, signal?: AbortSignal) =>
  api<AdminOrder>(`${BASE}/${encodeURIComponent(id)}`, { signal });

export type OrderAction = "process" | "ship" | "deliver" | "refund";
export const runOrderAction = (id: number, action: OrderAction) =>
  api<AdminOrder>(`${BASE}/${id}/${action}`, { method: "POST" });

// The one valid next step for each status (a convenience: Order refuses anything else with 409).
export const NEXT_STEP: Partial<Record<OrderStatus, { action: OrderAction; label: string }>> = {
  PAID: { action: "process", label: "Start processing" },
  PROCESSING: { action: "ship", label: "Mark as shipped" },
  SHIPPED: { action: "deliver", label: "Mark as delivered" },
};

// A refund is possible until the order has shipped (ADR-0010).
export const canRefund = (status: OrderStatus) => status === "PAID" || status === "PROCESSING";

export const FILTER_STATUSES: OrderStatus[] = [
  "PENDING", "PENDING_PAYMENT", "PAID", "PROCESSING", "SHIPPED", "DELIVERED", "FAILED", "CANCELLED", "REFUNDED",
];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const isUserId = (value: string) => UUID.test(value);

// The message for a failed order call. A 409 carries Order's own explanation ("another admin moved it first"), so the
// page shows that text.
export function describeAdminOrderError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return "Your session has expired. Please log in again.";
    if (err.status === 403) return "You do not have permission to do this.";
    if (err.status === 404) return "This order was not found.";
    if (err.status === 409) {
      const why = err.problem.detail ?? err.problem.title;
      return `The order could not be changed${why ? `: ${why}` : ""}. It has been reloaded.`;
    }
    if (err.status === 503) return "A service is busy right now. Nothing was changed; please try again in a moment.";
  }
  return describeError(err);
}
