import { useState } from "react";
import { Link } from "react-router";
import { useAuth } from "../auth/AuthContext";
import { useCart } from "../cart/CartContext";
import { describeCartError, MAX_QUANTITY } from "../cart";
import type { Product } from "../catalog";

// The "Add to cart" part of the product page. Convenience only: Cart and the BFF check the role again.
export default function AddToCart({ product }: { product: Product }) {
  const { user, loading } = useAuth();
  const { add, busy } = useCart();
  const [quantity, setQuantity] = useState(1);
  const [message, setMessage] = useState<{ kind: "ok" | "error"; text: string } | null>(null);

  if (loading || user?.role === "ADMIN") return null; // admins do not shop, so they see no cart controls
  if (!user) {
    return (
      <p>
        <Link to="/login" className="underline">Sign in to add to cart</Link>
      </p>
    );
  }
  if (product.stockQuantity === 0) {
    return <button disabled className="rounded bg-slate-300 px-4 py-2 text-slate-600">Out of stock</button>;
  }

  async function onAdd() {
    setMessage(null);
    try {
      await add(product.id, quantity);
      setMessage({ kind: "ok", text: "Added to your cart." });
    } catch (err) {
      setMessage({ kind: "error", text: describeCartError(err) });
    }
  }

  return (
    <div>
      <div className="flex items-center gap-3">
        <label htmlFor="add-quantity" className="text-sm">Quantity</label>
        <select
          id="add-quantity"
          value={quantity}
          onChange={(e) => setQuantity(Number(e.target.value))}
          className="rounded border border-slate-300 px-2 py-1"
        >
          {Array.from({ length: MAX_QUANTITY }, (_, i) => i + 1).map((n) => (
            <option key={n} value={n}>{n}</option>
          ))}
        </select>
        <button
          onClick={() => void onAdd()}
          disabled={busy}
          className="rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50"
        >
          Add to cart
        </button>
      </div>
      {message?.kind === "ok" && (
        <p role="status" className="mt-2 text-sm text-green-700">
          {message.text} <Link to="/cart" className="underline">View cart</Link>
        </p>
      )}
      {message?.kind === "error" && <p role="alert" className="mt-2 text-sm text-red-700">{message.text}</p>}
    </div>
  );
}
