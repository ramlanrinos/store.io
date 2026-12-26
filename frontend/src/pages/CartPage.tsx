import { useEffect, useState } from "react";
import { Link } from "react-router";
import { useCart } from "../cart/CartContext";
import { describeCartError, MAX_QUANTITY, type CartLine } from "../cart";
import { formatPrice } from "../catalog";

const money = (value: number | null) => (value === null ? "—" : formatPrice(value));

// A line that cannot be bought as it is: the product is gone, out of stock, or there is less than the quantity.
function stockProblem(line: CartLine): string | null {
  if (!line.available) return "No longer available. Remove it to continue; it is not counted in the total.";
  if (line.stockQuantity === 0) return "Out of stock. Remove it, or come back later.";
  if (line.stockQuantity !== null && line.quantity > line.stockQuantity) {
    return `Only ${line.stockQuantity} left in stock. Lower the quantity to ${line.stockQuantity} or less.`;
  }
  return null;
}

export default function CartPage() {
  const { cart, loading, error, busy, reload, setQuantity, remove } = useCart();
  const [actionError, setActionError] = useState<string | null>(null);

  // The cart holds live data (stock and prices change), so every visit asks again.
  useEffect(() => {
    void reload();
  }, [reload]);

  async function run(action: () => Promise<void>) {
    setActionError(null);
    try {
      await action();
    } catch (err) {
      setActionError(describeCartError(err));
    }
  }

  if (!cart && error !== undefined) {
    return (
      <section>
        <h2 className="mb-3 text-xl font-semibold">Your cart</h2>
        <p role="alert" className="mb-3 text-red-700">{describeCartError(error)}</p>
        <button onClick={() => void reload()} className="rounded border border-slate-300 px-3 py-1">Try again</button>
      </section>
    );
  }
  if (!cart) return <p>Loading your cart…</p>;

  if (cart.items.length === 0) {
    return (
      <section>
        <h2 className="mb-3 text-xl font-semibold">Your cart</h2>
        <p className="mb-3">Your cart is empty.</p>
        <Link to="/" className="underline">Browse products</Link>
      </section>
    );
  }

  return (
    <section aria-busy={busy || loading}>
      <h2 className="mb-3 text-xl font-semibold">Your cart</h2>
      {actionError && <p role="alert" className="mb-3 text-red-700">{actionError}</p>}
      {error !== undefined && <p role="alert" className="mb-3 text-red-700">{describeCartError(error)}</p>}
      <ul className="divide-y divide-slate-200 rounded border border-slate-200 bg-white">
        {cart.items.map((line) => {
          const problem = stockProblem(line);
          const name = line.name ?? `Product ${line.productId}`;
          return (
            <li key={line.productId} className="flex flex-wrap items-center gap-4 p-3">
              <div className="min-w-48 flex-1">
                {line.available ? (
                  <Link to={`/products/${line.productId}`} className="font-medium underline">{name}</Link>
                ) : (
                  <span className="font-medium text-slate-500">{name}</span>
                )}
                <p className="text-sm text-slate-500">{money(line.unitPrice)} each</p>
                {problem && <p role="alert" className="mt-1 text-sm text-red-700">{problem}</p>}
              </div>
              {line.available && (
                <select
                  aria-label={`Quantity of ${name}`}
                  value={line.quantity}
                  disabled={busy}
                  onChange={(e) => void run(() => setQuantity(line.productId, Number(e.target.value)))}
                  className="rounded border border-slate-300 px-2 py-1"
                >
                  {Array.from({ length: MAX_QUANTITY }, (_, i) => i + 1).map((n) => (
                    <option key={n} value={n}>{n}</option>
                  ))}
                </select>
              )}
              <p className="w-28 text-right font-semibold">{money(line.lineTotal)}</p>
              <button
                aria-label={`Remove ${name}`}
                disabled={busy}
                onClick={() => void run(() => remove(line.productId))}
                className="rounded border border-slate-300 px-3 py-1 disabled:opacity-50"
              >
                Remove
              </button>
            </li>
          );
        })}
      </ul>
      <p className="mt-4 text-right text-lg">
        Total ({cart.itemCount} {cart.itemCount === 1 ? "item" : "items"}):{" "}
        <strong data-testid="cart-total">{formatPrice(cart.total)}</strong>
      </p>
      <p className="mt-3 text-right">
        <Link to="/checkout" className="inline-block rounded bg-slate-900 px-4 py-2 text-white">Proceed to checkout</Link>
      </p>
    </section>
  );
}
