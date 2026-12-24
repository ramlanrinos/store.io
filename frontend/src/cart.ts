import { api, ApiError } from "./api";

// The cart, read through the BFF (/bff/cart*). The browser only shows what Cart sends: names, current prices, stock,
// line totals, the cart total and the item count are all computed by the backend. Prices are formatted for display,
// never calculated here.

export interface CartLine {
  productId: number;
  // A product that is no longer sold has available = false and no name, price or line total.
  name: string | null;
  unitPrice: number | null; // LKR
  quantity: number;
  lineTotal: number | null; // LKR
  stockQuantity: number | null;
  imageUrl: string | null;
  available: boolean;
}

export interface Cart {
  items: CartLine[];
  total: number; // LKR, without the unavailable lines
  itemCount: number; // units, without the unavailable lines
}

export const MAX_QUANTITY = 10; // Cart's rule: 1 to 10 per product

export const fetchCart = (signal?: AbortSignal) => api<Cart>("/bff/cart", { signal });

export const addToCart = (productId: number, quantity: number) =>
  api("/bff/cart/items", { method: "POST", body: { productId, quantity } });

export const setCartQuantity = (productId: number, quantity: number) =>
  api(`/bff/cart/items/${productId}`, { method: "PUT", body: { quantity } });

export const removeFromCart = (productId: number) => api(`/bff/cart/items/${productId}`, { method: "DELETE" });

// Turns an error from a cart call into a message for the user. (describeError in api.ts is written for the login
// forms: it would say "Wrong email or password" for a 401 and "An account with this email already exists" for a 409.)
export function describeCartError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return "Your session has expired. Please sign in again.";
    if (err.status === 403) return "Only customers can use the cart.";
    if (err.status === 404) {
      return err.problem.title === "Item not in cart"
        ? "That item is no longer in your cart."
        : "This product is no longer available.";
    }
    if (err.status === 409) return "Your cart is full (50 different products). Remove something first.";
    if (err.status === 400) return err.problem.detail ?? `Please choose a quantity from 1 to ${MAX_QUANTITY}.`;
    if (err.status === 503) return "The shop is busy right now (the product catalog is not answering). Please try again in a moment.";
    if (err.status >= 500) return "The server is not available. Please try again later.";
    return err.message;
  }
  return "Could not reach the server. Please try again later.";
}
