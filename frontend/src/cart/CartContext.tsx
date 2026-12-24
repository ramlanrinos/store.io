import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useAuth } from "../auth/AuthContext";
import { addToCart, fetchCart, removeFromCart, setCartQuantity, type Cart } from "../cart";

interface CartState {
  cart: Cart | null; // null until the first answer, and always null for visitors and admins
  loading: boolean; // true while the cart is being (re)loaded
  error: unknown; // the last load error, if any
  busy: boolean; // true while a change (add, quantity, remove) is in flight
  reload: () => Promise<void>;
  add: (productId: number, quantity: number) => Promise<void>;
  setQuantity: (productId: number, quantity: number) => Promise<void>;
  remove: (productId: number) => Promise<void>;
}

const CartContext = createContext<CartState | null>(null);

// Holds the signed-in customer's cart for the header count and the cart page. It keeps nothing of its own: after
// every change it asks the backend for the cart again, because the totals are the backend's business.
export function CartProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const isCustomer = user?.role === "CUSTOMER";
  const [cart, setCart] = useState<Cart | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<unknown>(undefined);
  const [busy, setBusy] = useState(false);
  const latest = useRef(0); // only the newest load may update the screen

  const reload = useCallback(async () => {
    if (!isCustomer) return;
    const mine = ++latest.current;
    setLoading(true);
    try {
      const fresh = await fetchCart();
      if (mine === latest.current) {
        setCart(fresh);
        setError(undefined);
      }
    } catch (err) {
      if (mine === latest.current) setError(err);
    } finally {
      if (mine === latest.current) setLoading(false);
    }
  }, [isCustomer]);

  // Load when a customer signs in; forget everything when the customer signs out or is not a customer.
  useEffect(() => {
    if (isCustomer) {
      void reload();
    } else {
      latest.current++;
      setCart(null);
      setError(undefined);
      setLoading(false);
    }
  }, [isCustomer, reload]);

  // A change that fails throws to the caller (which shows the message); the cart is reloaded either way.
  const change = useCallback(
    async (action: () => Promise<unknown>) => {
      setBusy(true);
      try {
        await action();
      } finally {
        await reload();
        setBusy(false);
      }
    },
    [reload],
  );

  const value = useMemo<CartState>(
    () => ({
      cart,
      loading,
      error,
      busy,
      reload,
      add: (productId, quantity) => change(() => addToCart(productId, quantity)),
      setQuantity: (productId, quantity) => change(() => setCartQuantity(productId, quantity)),
      remove: (productId) => change(() => removeFromCart(productId)),
    }),
    [cart, loading, error, busy, reload, change],
  );
  return <CartContext.Provider value={value}>{children}</CartContext.Provider>;
}

export function useCart(): CartState {
  const ctx = useContext(CartContext);
  if (!ctx) throw new Error("useCart must be used inside CartProvider");
  return ctx;
}
