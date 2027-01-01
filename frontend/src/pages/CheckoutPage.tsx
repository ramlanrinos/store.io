import { useRef, useState, type ChangeEvent, type FormEvent } from "react";
import { Link, useNavigate } from "react-router";
import { useEffect } from "react";
import { useCart } from "../cart/CartContext";
import { describeCartError } from "../cart";
import { formatPrice } from "../catalog";
import {
  backendFieldErrors, describeCheckoutError, describeShortItem, fieldLabel, keyIsSpent, newIdempotencyKey, placeOrder,
  shortItems, validateShipping,
  type ShippingField, type ShippingForm, type ShortItem,
} from "../orders";

const EMPTY: ShippingForm = { name: "", line1: "", line2: "", city: "", phone: "" };
const FIELDS: { field: ShippingField; autoComplete: string }[] = [
  { field: "name", autoComplete: "name" },
  { field: "line1", autoComplete: "address-line1" },
  { field: "line2", autoComplete: "address-line2" },
  { field: "city", autoComplete: "address-level2" },
  { field: "phone", autoComplete: "tel" },
];

export default function CheckoutPage() {
  const { cart, loading, error, reload } = useCart();
  const navigate = useNavigate();
  const [form, setForm] = useState<ShippingForm>(EMPTY);
  const [fieldErrors, setFieldErrors] = useState<Partial<Record<ShippingField, string>>>({});
  const [message, setMessage] = useState<string | null>(null);
  const [shortages, setShortages] = useState<ShortItem[] | null>(null);
  const [busy, setBusy] = useState(false);
  // Set at once on the first click. State would be too slow: a quick double click can fire twice before React
  // re-renders the disabled button.
  const submitting = useRef(false);
  // One key per checkout attempt. Order creates at most one order for a key, so a retry after "no answer" is safe.
  // It is replaced when the server gave a final answer, because the next try is a new attempt.
  const idempotencyKey = useRef(newIdempotencyKey());

  // The cart holds live data, so every visit asks again.
  useEffect(() => {
    void reload();
  }, [reload]);

  if (!cart && error !== undefined) {
    return (
      <section>
        <h2 className="mb-3 text-xl font-semibold">Checkout</h2>
        <p role="alert" className="mb-3 text-red-700">{describeCartError(error)}</p>
        <button onClick={() => void reload()} className="rounded border border-slate-300 px-3 py-1">Try again</button>
      </section>
    );
  }
  if (!cart) return <p>Loading your cart…</p>;
  if (cart.items.length === 0) {
    return (
      <section>
        <h2 className="mb-3 text-xl font-semibold">Checkout</h2>
        <p className="mb-3">Your cart is empty, so there is nothing to order.</p>
        <Link to="/" className="underline">Browse products</Link>
      </section>
    );
  }
  const nameOf = (productId: number) => cart.items.find((l) => l.productId === productId)?.name ?? `Product ${productId}`;
  const unavailable = cart.items.filter((l) => !l.available);
  if (unavailable.length > 0) {
    return (
      <section>
        <h2 className="mb-3 text-xl font-semibold">Checkout</h2>
        <p role="alert" className="mb-3 text-red-700">
          Some products in your cart are no longer sold. Remove them before you check out.
        </p>
        <Link to="/cart" className="underline">Back to your cart</Link>
      </section>
    );
  }

  function change(field: ShippingField) {
    return (e: ChangeEvent<HTMLInputElement>) => setForm((f) => ({ ...f, [field]: e.target.value }));
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (submitting.current) return;
    submitting.current = true;
    setMessage(null);
    setShortages(null);
    const problems = validateShipping(form);
    setFieldErrors(problems);
    if (Object.keys(problems).length > 0) {
      submitting.current = false;
      return;
    }
    setBusy(true);
    try {
      const order = await placeOrder(form, idempotencyKey.current);
      void reload(); // the backend emptied the cart: the header count must follow
      navigate(`/orders/${order.id}/pay`, { replace: true }); // next step: pay for it
    } catch (err) {
      if (keyIsSpent(err)) idempotencyKey.current = newIdempotencyKey();
      const short = shortItems(err);
      if (short) {
        setShortages(short);
        void reload(); // show the current stock in the cart
      } else {
        const fromBackend = backendFieldErrors(err);
        setFieldErrors(fromBackend);
        setMessage(Object.keys(fromBackend).length > 0 ? "Please correct the highlighted fields." : describeCheckoutError(err));
      }
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <section>
      <h2 className="mb-3 text-xl font-semibold">Checkout</h2>
      <div className="grid gap-6 md:grid-cols-2">
        <div>
          <h3 className="mb-2 font-medium">Order summary</h3>
          <ul className="divide-y divide-slate-200 rounded border border-slate-200 bg-white">
            {cart.items.map((line) => (
              <li key={line.productId} className="flex items-center justify-between gap-3 p-3 text-sm">
                <span>{line.name} × {line.quantity}</span>
                <span className="font-semibold">{line.lineTotal === null ? "—" : formatPrice(line.lineTotal)}</span>
              </li>
            ))}
          </ul>
          <p className="mt-3 text-right text-lg">
            Total: <strong data-testid="checkout-total">{formatPrice(cart.total)}</strong>
          </p>
          <p className="mt-1 text-sm text-slate-500">
            Prices and stock are confirmed when you place the order. <Link to="/cart" className="underline">Change your cart</Link>
          </p>
        </div>

        <form onSubmit={(e) => void onSubmit(e)} noValidate className="space-y-3 rounded border border-slate-200 bg-white p-4">
          <h3 className="font-medium">Delivery address</h3>
          {FIELDS.map(({ field, autoComplete }) => (
            <div key={field}>
              <label htmlFor={`ship-${field}`} className="mb-1 block text-sm font-medium">
                {fieldLabel(field)}{field === "line2" ? " (optional)" : ""}
              </label>
              <input
                id={`ship-${field}`}
                value={form[field]}
                onChange={change(field)}
                autoComplete={autoComplete}
                aria-invalid={fieldErrors[field] ? true : undefined}
                aria-describedby={fieldErrors[field] ? `ship-${field}-error` : undefined}
                className="w-full rounded border border-slate-300 px-3 py-2"
              />
              {fieldErrors[field] && (
                <p id={`ship-${field}-error`} className="mt-1 text-sm text-red-700">{fieldErrors[field]}</p>
              )}
            </div>
          ))}
          {message && <p role="alert" className="text-sm text-red-700">{message}</p>}
          {shortages && (
            <div role="alert" className="rounded border border-red-200 bg-red-50 p-3 text-sm text-red-800">
              <p className="mb-1 font-medium">Not enough stock for your order. Nothing was ordered.</p>
              <ul className="mb-2 list-disc pl-5">
                {shortages.map((s) => (
                  <li key={s.productId}>{describeShortItem(s, nameOf(s.productId))}</li>
                ))}
              </ul>
              <Link to="/cart" className="underline">Back to your cart</Link>
            </div>
          )}
          <button type="submit" disabled={busy || loading} className="rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50">
            {busy ? "Placing order…" : "Place order"}
          </button>
        </form>
      </div>
    </section>
  );
}
