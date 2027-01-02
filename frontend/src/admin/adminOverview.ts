import { api } from "../api";
import type { Page } from "../catalog";
import type { AdminProduct } from "./adminCatalog";
import type { OrderStatus } from "../orders";

// The admin dashboard and the low-stock list, read through the BFF (/bff/admin/dashboard, /bff/admin/low-stock).
// Every number on the dashboard is sent by the backend. The browser only formats it, it never adds or subtracts.

export type Part<T> = { status: "OK"; data: T } | { status: "UNAVAILABLE" };

export interface OrderSummary {
  period: string;
  totalOrders: number;
  ordersByStatus: Record<OrderStatus, number>;
  revenue: { currency: string; gross: number; refunded: number; net: number };
}

export interface CustomerSummary {
  total: number;
  active: number;
  locked: number;
  registeredLast7Days: number;
}

export interface Dashboard {
  orders: Part<OrderSummary>;
  customers: Part<CustomerSummary>;
  lowStock: Part<{ count: number }>;
}

export const PERIODS = [
  { value: "ALL", label: "All time" },
  { value: "LAST_30_DAYS", label: "Last 30 days" },
  { value: "LAST_7_DAYS", label: "Last 7 days" },
] as const;
export type Period = (typeof PERIODS)[number]["value"];

export const fetchDashboard = (period: Period, signal?: AbortSignal) =>
  api<Dashboard>(`/bff/admin/dashboard?${new URLSearchParams({ period })}`, { signal });

export const LOW_STOCK_THRESHOLD = 5;
export const LOW_STOCK_PAGE_SIZE = 20;

export const fetchLowStock = (page: number, signal?: AbortSignal) =>
  api<Page<AdminProduct>>(
    `/bff/admin/low-stock?${new URLSearchParams({ threshold: String(LOW_STOCK_THRESHOLD), page: String(page), size: String(LOW_STOCK_PAGE_SIZE) })}`,
    { signal },
  );

// Order states in the order an order moves through them, then the ones that end it.
export const STATUS_ORDER: OrderStatus[] = [
  "PENDING", "PENDING_PAYMENT", "PAID", "PROCESSING", "SHIPPED", "DELIVERED", "FAILED", "CANCELLED", "REFUNDED",
];
export const STATUS_LABEL: Record<OrderStatus, string> = {
  PENDING: "Pending",
  PENDING_PAYMENT: "Waiting for payment",
  PAID: "Paid",
  PROCESSING: "Processing",
  SHIPPED: "Shipped",
  DELIVERED: "Delivered",
  FAILED: "Failed",
  CANCELLED: "Cancelled",
  REFUNDED: "Refunded",
};

// First 8 characters of the account id, shown next to the role (the email is not known to the browser).
export const shortId = (id: string) => id.slice(0, 8);
