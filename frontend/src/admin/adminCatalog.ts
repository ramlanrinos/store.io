import { api, ApiError, describeError } from "../api";
import type { Page, Product } from "../catalog";

// Admin product management through the BFF (/bff/admin/products). Needs an ADMIN session. The checks in this file
// are a convenience so an obvious mistake does not need a round trip: Catalog checks everything again and is the
// authority. Prices are sent as a JSON number built from text that passed the check below (at most 10 digits before
// the point and 2 after), so the number is exact and the browser never does arithmetic on money.

export interface AdminProduct extends Product {
  active: boolean;
}

export interface AdminSearch {
  q?: string;
  categoryId?: string;
  active?: string; // "true" or "false"; empty means both
  sort: string;
  page: number;
}

export const ADMIN_PAGE_SIZE = 20;
const BASE = "/bff/admin/products";

export function fetchAdminProducts(search: AdminSearch, signal?: AbortSignal) {
  const query = new URLSearchParams({ sort: search.sort, page: String(search.page), size: String(ADMIN_PAGE_SIZE) });
  for (const key of ["q", "categoryId", "active"] as const) {
    const value = search[key];
    if (value) query.set(key, value);
  }
  return api<Page<AdminProduct>>(`${BASE}?${query}`, { signal });
}

export const fetchAdminProduct = (id: string, signal?: AbortSignal) =>
  api<AdminProduct>(`${BASE}/${encodeURIComponent(id)}`, { signal });

export interface ProductPayload {
  categoryId: number;
  name: string;
  description: string;
  price: number;
  stockQuantity: number;
  imageUrl?: string;
  active: boolean;
}

export const createProduct = (payload: ProductPayload) => api<AdminProduct>(BASE, { method: "POST", body: payload });
export const updateProduct = (id: string, payload: ProductPayload) =>
  api<AdminProduct>(`${BASE}/${encodeURIComponent(id)}`, { method: "PUT", body: payload });
export const deleteProduct = (id: number) => api<void>(`${BASE}/${id}`, { method: "DELETE" });
export const restoreProduct = (id: number) => api<AdminProduct>(`${BASE}/${id}/restore`, { method: "POST" });

// What the form holds: everything is text until it has been checked.
export interface ProductForm {
  categoryId: string;
  name: string;
  description: string;
  price: string;
  stockQuantity: string;
  imageUrl: string;
  active: boolean;
}

export const emptyForm: ProductForm = {
  categoryId: "",
  name: "",
  description: "",
  price: "",
  stockQuantity: "0",
  imageUrl: "",
  active: true,
};

export const formFromProduct = (p: AdminProduct): ProductForm => ({
  categoryId: String(p.categoryId),
  name: p.name,
  description: p.description,
  price: p.price.toFixed(2),
  stockQuantity: String(p.stockQuantity),
  imageUrl: p.imageUrl ?? "",
  active: p.active,
});

export type FormErrors = Partial<Record<keyof ProductForm, string>>;

// The same rules Catalog applies (ProductRequest). Returns one message per bad field.
export function validateForm(form: ProductForm): FormErrors {
  const errors: FormErrors = {};
  if (!form.categoryId) errors.categoryId = "Choose a category.";
  const name = form.name.trim();
  if (!name) errors.name = "Enter a name.";
  else if (name.length > 160) errors.name = "The name can have at most 160 characters.";
  const description = form.description.trim();
  if (!description) errors.description = "Enter a description.";
  else if (description.length > 5000) errors.description = "The description can have at most 5000 characters.";
  if (!/^\d{1,10}(\.\d{1,2})?$/.test(form.price.trim())) {
    errors.price = "Enter a price like 1890 or 1890.50 (0 or more, at most 2 decimals).";
  }
  const stock = form.stockQuantity.trim();
  if (!/^\d{1,9}$/.test(stock)) errors.stockQuantity = "Enter a whole number, 0 or more.";
  const image = form.imageUrl.trim();
  if (image && !/^https?:\/\/\S+$/.test(image)) errors.imageUrl = "Enter an http or https address, or leave it empty.";
  else if (image.length > 500) errors.imageUrl = "The address can have at most 500 characters.";
  return errors;
}

// Call only after validateForm returned no errors.
export function toPayload(form: ProductForm): ProductPayload {
  const image = form.imageUrl.trim();
  return {
    categoryId: Number(form.categoryId),
    name: form.name.trim(),
    description: form.description.trim(),
    price: Number(form.price.trim()),
    stockQuantity: Number(form.stockQuantity.trim()),
    ...(image ? { imageUrl: image } : {}),
    active: form.active,
  };
}

// describeError() words a 401 as "Wrong email or password", which makes no sense on an admin page.
export function describeAdminError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return "Your session has expired. Please log in again.";
    if (err.status === 403) return "You do not have permission to do this.";
  }
  return describeError(err);
}

export const isSessionError = (err: unknown) => err instanceof ApiError && err.status === 401;
