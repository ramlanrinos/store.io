import { api } from "./api";

// The public catalog, read through the BFF (/bff/catalog/*). The browser only shows what Catalog sends:
// searching, sorting, paging and money all happen on the server. Prices are formatted here, never calculated.

export interface Category {
  id: number;
  name: string;
  slug: string;
}

export interface Product {
  id: number;
  categoryId: number;
  categoryName: string;
  name: string;
  description: string;
  price: number; // LKR
  stockQuantity: number;
  imageUrl: string | null;
}

export interface Page<T> {
  content: T[];
  page: number; // starts at 0
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ProductSearch {
  q?: string;
  categoryId?: string;
  minPrice?: string;
  maxPrice?: string;
  sort: string;
  page: number;
}

export const PAGE_SIZE = 12;

export const fetchCategories = (signal?: AbortSignal) => api<Category[]>("/bff/catalog/categories", { signal });

export function fetchProducts(search: ProductSearch, signal?: AbortSignal) {
  const query = new URLSearchParams({ sort: search.sort, page: String(search.page), size: String(PAGE_SIZE) });
  for (const key of ["q", "categoryId", "minPrice", "maxPrice"] as const) {
    const value = search[key];
    if (value) query.set(key, value);
  }
  return api<Page<Product>>(`/bff/catalog/products?${query}`, { signal });
}

export const fetchProduct = (id: string, signal?: AbortSignal) =>
  api<Product>(`/bff/catalog/products/${encodeURIComponent(id)}`, { signal });

const lkr = new Intl.NumberFormat("en-LK", { style: "currency", currency: "LKR" });
export const formatPrice = (price: number) => lkr.format(price);
