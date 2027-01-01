import { api, ApiError } from "./api";
import type { Page } from "./catalog";

// Checkout and the customer's orders, read through the BFF (/bff/orders*). The browser only shows what Order sends:
// the status, the prices paid, line totals and the total are all computed by the backend. The checks in
// validateShipping are a convenience for fast feedback; the backend stays the authority.

export type OrderStatus =
  | "PENDING"
  | "PENDING_PAYMENT"
  | "PAID"
  | "PROCESSING"
  | "SHIPPED"
  | "DELIVERED"
  | "FAILED"
  | "CANCELLED"
  | "REFUNDED";

export interface Shipping {
  name: string;
  line1: string;
  line2: string | null;
  city: string;
  phone: string;
}

export interface OrderItem {
  productId: number;
  name: string;
  unitPrice: number; // LKR, the price at checkout (a snapshot)
  quantity: number;
  lineTotal: number;
}

export interface Order {
  id: number;
  status: OrderStatus;
  total: number; // LKR
  shipping: Shipping;
  items: OrderItem[];
  failedAttempts: number; // declined payment attempts so far
  paymentPending: boolean; // a (delayed) payment attempt is still running
  paymentId: number | null; // the live payment (pending, paid or refunded), if there is one
  createdAt: string;
}

export interface OrderRow {
  id: number;
  status: OrderStatus;
  total: number;
  createdAt: string;
}

export const ORDERS_PAGE_SIZE = 10;

export interface ShippingForm {
  name: string;
  line1: string;
  line2: string;
  city: string;
  phone: string;
}
export type ShippingField = keyof ShippingForm;

// A random key for one checkout attempt (8 to 64 characters of letters, digits, - and _, as Order requires).
// crypto.randomUUID only exists on secure pages (https or localhost), so there is a fallback.
export function newIdempotencyKey(): string {
  if (typeof crypto.randomUUID === "function") return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

// The same key sent twice never creates two orders (Order replays the first one). So the key must survive when we do
// not know how an attempt ended (no answer, a gateway error, "still in progress"), and must be replaced once the
// server gave a final answer (an order, a stock problem, a validation error, "failed"): the next try is a new one.
export function keyIsSpent(err: unknown): boolean {
  if (!(err instanceof ApiError)) return false; // no answer at all: the order may exist
  if (err.status === 409 && err.problem.title === "Checkout in progress") return false;
  return (err.status >= 400 && err.status < 500) || err.status === 503;
}

export const placeOrder = (form: ShippingForm, idempotencyKey: string) =>
  api<Order>("/bff/orders", {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: {
      shipping: {
        name: form.name.trim(),
        line1: form.line1.trim(),
        ...(form.line2.trim() ? { line2: form.line2.trim() } : {}),
        city: form.city.trim(),
        phone: form.phone.trim(),
      },
    },
  });

export const fetchOrders = (page: number, signal?: AbortSignal) =>
  api<Page<OrderRow>>(`/bff/orders?page=${page}&size=${ORDERS_PAGE_SIZE}`, { signal });

export const fetchOrder = (id: string, signal?: AbortSignal) =>
  api<Order>(`/bff/orders/${encodeURIComponent(id)}`, { signal });

// Cancels an unpaid order, or refunds a PAID one (Order does the refund first, then returns the stock).
export const cancelOrder = (id: number) => api<Order>(`/bff/orders/${id}/cancel`, { method: "POST" });

// The demo outcomes of a payment attempt (ADR-0009). The browser only chooses one; Order uses its own stored total
// and builds the idempotency key, so a double click is the same attempt and a retry after a decline is a new one.
export type Scenario = "SUCCESS" | "DECLINED" | "DELAYED";
export const payOrder = (id: number, scenario: Scenario) =>
  api<Order>(`/bff/orders/${id}/pay`, { method: "POST", body: { scenario } });

export interface Transaction {
  id: number;
  type: string; // CHARGE or REFUND
  amount: number; // LKR
  outcome: string;
  createdAt: string;
}

export const fetchTransactions = (paymentId: number, signal?: AbortSignal) =>
  api<Transaction[]>(`/bff/payments/${paymentId}/transactions`, { signal });

// How the pay page watches a payment that is still pending. Tests make these short.
export const POLL = { intervalMs: 2000, giveUpMs: 120_000 };

// The same rules as the Order service, so an obvious mistake needs no round trip.
const PHONE = /^\+?[0-9][0-9 -]{6,18}[0-9]$/;
const LIMITS: Record<ShippingField, number> = { name: 100, line1: 150, line2: 150, city: 80, phone: 20 };
const LABELS: Record<ShippingField, string> = {
  name: "Full name",
  line1: "Address line 1",
  line2: "Address line 2",
  city: "City",
  phone: "Phone",
};
export const fieldLabel = (field: ShippingField) => LABELS[field];

export function validateShipping(form: ShippingForm): Partial<Record<ShippingField, string>> {
  const errors: Partial<Record<ShippingField, string>> = {};
  for (const field of ["name", "line1", "city", "phone"] as const) {
    if (!form[field].trim()) errors[field] = `${LABELS[field]} is required.`;
  }
  for (const field of ["name", "line1", "line2", "city"] as const) {
    if (!errors[field] && form[field].trim().length > LIMITS[field]) {
      errors[field] = `${LABELS[field]} can have at most ${LIMITS[field]} characters.`;
    }
  }
  if (!errors.phone && !PHONE.test(form.phone.trim())) {
    errors.phone = "Enter a phone number of 8 to 20 digits (spaces, dashes and a leading + are fine).";
  }
  return errors;
}

// The backend's field errors look like { field: "shipping.name", message: "..." }: map them to our form fields.
export function backendFieldErrors(err: unknown): Partial<Record<ShippingField, string>> {
  const out: Partial<Record<ShippingField, string>> = {};
  if (err instanceof ApiError && err.status === 400) {
    for (const e of err.problem.errors ?? []) {
      const field = e.field?.replace(/^shipping\./, "") as ShippingField | undefined;
      if (field && field in LABELS && e.message) out[field] = e.message;
    }
  }
  return out;
}

export interface ShortItem {
  productId: number;
  requested: number;
  available: number;
  reason: "NOT_FOUND" | "INACTIVE" | "INSUFFICIENT_STOCK";
}

// A 409 "Insufficient stock" lists every product that could not be reserved. Nothing was reserved.
export function shortItems(err: unknown): ShortItem[] | null {
  if (!(err instanceof ApiError) || err.status !== 409 || err.problem.title !== "Insufficient stock") return null;
  return ((err.problem as { errors?: unknown }).errors as ShortItem[] | undefined) ?? [];
}

export function describeShortItem(item: ShortItem, name: string): string {
  if (item.reason !== "INSUFFICIENT_STOCK") return `${name}: no longer available.`;
  if (item.available === 0) return `${name}: out of stock.`;
  return `${name}: you asked for ${item.requested}, but only ${item.available} left in stock.`;
}

// Turns an error from an order call into a message for the user. (describeError in api.ts is written for the login
// forms and would be wrong here.)
export function describeOrderError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return "Your session has expired. Please sign in again.";
    if (err.status === 403) return "Only customers can place orders.";
    if (err.status === 404) return "This order was not found.";
    if (err.status === 400 && err.problem.title === "Cart is empty") return "Your cart is empty.";
    if (err.status === 400) return "Please check the form and try again.";
    if (err.status === 409) return "This order can no longer be changed (it may already be paid or cancelled, or a payment is still running).";
    if (err.status === 503) return "The shop is busy right now. Please try again in a moment; nothing was changed.";
    if (err.status >= 500) return "The server is not available. Please try again later.";
    return err.message;
  }
  return "Could not reach the server. Please try again later.";
}

// The message for a failed checkout. Most answers are the same as for other order calls.
export function describeCheckoutError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 409 && err.problem.title === "Checkout in progress") {
      return "Your order is still being placed. Wait a moment, then press Place order again.";
    }
    if (err.status === 409 && err.problem.title === "Checkout already failed") {
      return "The earlier attempt did not go through. Press Place order to try again.";
    }
    if (err.status === 422) return "Your details changed after the first try. Please check them and press Place order again.";
  }
  return describeOrderError(err);
}

const dateFormat = new Intl.DateTimeFormat("en-LK", { dateStyle: "medium", timeStyle: "short" });
export const formatDate = (iso: string) => dateFormat.format(new Date(iso));
