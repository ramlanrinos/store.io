import { useEffect, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { ApiError } from "../api";
import { formatPrice } from "../catalog";
import { describeOrderError, fetchOrder, payOrder, POLL, type Order, type Scenario } from "../orders";
import { useRemote } from "../useRemote";
import { StatusBadge } from "./OrderParts";

const SCENARIOS: { value: Scenario; label: string; help: string }[] = [
  { value: "SUCCESS", label: "Success", help: "the payment goes through" },
  { value: "DECLINED", label: "Declined", help: "the bank says no, you can try again" },
  { value: "DELAYED", label: "Delayed", help: "the result arrives after a few seconds" },
];

// Pay for an order (ADR-0009). There are no card fields: this is a simulation, and the customer only picks the
// outcome to test. The amount and the idempotency key are never sent from here, Order owns both.
export default function PaymentPage() {
  const { id = "" } = useParams();
  const navigate = useNavigate();
  const validId = /^\d+$/.test(id);
  const loaded = useRemote((signal) => (validId ? fetchOrder(id, signal) : Promise.reject(new ApiError(404, {}))), id);
  const [latest, setLatest] = useState<Order | null>(null); // the order as the backend last sent it (pay answer or poll)
  const [scenario, setScenario] = useState<Scenario>("SUCCESS");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [gaveUp, setGaveUp] = useState(false);
  const submitting = useRef(false); // a second click before the first answer must not send a second request

  const order = latest && latest.id === loaded.data?.id ? latest : loaded.data;
  const waiting = order?.status === "PENDING_PAYMENT" && order.paymentPending;

  // While a delayed payment is pending, ask Order again every few seconds. It stops when the order is no longer
  // waiting, when the customer leaves the page, or after a while.
  useEffect(() => {
    if (!waiting) return;
    setGaveUp(false);
    const timer = setInterval(() => {
      fetchOrder(id).then(setLatest, () => undefined); // a failed poll is simply tried again next time
    }, POLL.intervalMs);
    const stop = setTimeout(() => {
      clearInterval(timer);
      setGaveUp(true);
    }, POLL.giveUpMs);
    return () => {
      clearInterval(timer);
      clearTimeout(stop);
    };
  }, [waiting, id]);

  useEffect(() => {
    if (order?.status === "PAID") navigate(`/orders/${order.id}/confirmation`, { replace: true });
  }, [order?.status, order?.id, navigate]);

  if (loaded.error instanceof ApiError && loaded.error.status === 404) {
    return (
      <section>
        <h2 className="mb-2 text-lg font-medium">Order not found</h2>
        <p className="mb-4">This order does not exist, or it is not yours.</p>
        <Link to="/orders" className="underline">My orders</Link>
      </section>
    );
  }
  if (loaded.error !== undefined) return <p role="alert" className="text-red-700">{describeOrderError(loaded.error)}</p>;
  if (!order) return <p>Loading…</p>;

  const o = order;

  async function onPay() {
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setError(null);
    try {
      setLatest(await payOrder(o.id, scenario));
    } catch (err) {
      setError(describeOrderError(err));
      if (err instanceof ApiError && err.status === 409) fetchOrder(String(o.id)).then(setLatest, () => undefined);
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <section>
      <h2 className="mb-1 text-xl font-semibold">Pay for order #{o.id}</h2>
      <p className="mb-4 flex items-center gap-2 text-slate-600">
        <StatusBadge status={o.status} /> Total: <strong data-testid="order-total">{formatPrice(o.total)}</strong>
      </p>
      <p className="mb-4 rounded border border-amber-300 bg-amber-50 p-3 text-sm">
        <strong>Demo only.</strong> No real payment happens and there are no card fields. Never type real card details
        anywhere on this site. Choose the result you want to try.
      </p>

      {o.status === "PENDING_PAYMENT" && !o.paymentPending && (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void onPay();
          }}
        >
          {o.failedAttempts > 0 && (
            <p role="alert" className="mb-3 text-red-700">
              Payment declined ({o.failedAttempts} declined so far). You can try again.
            </p>
          )}
          <fieldset className="mb-4">
            <legend className="mb-1 font-medium">Demo result</legend>
            {SCENARIOS.map((s) => (
              <label key={s.value} className="mb-1 flex items-center gap-2">
                <input type="radio" name="scenario" value={s.value} checked={scenario === s.value} onChange={() => setScenario(s.value)} />
                <span><strong>{s.label}</strong>: {s.help}</span>
              </label>
            ))}
          </fieldset>
          {error && <p role="alert" className="mb-3 text-red-700">{error}</p>}
          <button type="submit" disabled={busy} className="rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50">
            {busy ? "Paying…" : `Pay ${formatPrice(o.total)}`}
          </button>
        </form>
      )}

      {waiting && (
        <div role="status">
          {gaveUp ? (
            <p>
              Still waiting for the payment result. You can leave this page; the order will update by itself. See{" "}
              <Link to={`/orders/${o.id}`} className="underline">the order</Link> later.
            </p>
          ) : (
            <p>Waiting for the payment to complete… this page updates by itself.</p>
          )}
        </div>
      )}

      {o.status === "FAILED" && (
        <div role="alert" className="text-red-700">
          <p className="mb-2">The payment failed and this order was closed. The items are back in stock.</p>
          <Link to="/" className="underline">Continue shopping</Link>
        </div>
      )}

      {(o.status === "CANCELLED" || o.status === "REFUNDED" || o.status === "PENDING" || o.status === "PROCESSING"
        || o.status === "SHIPPED" || o.status === "DELIVERED") && (
        <p>
          This order can no longer be paid. <Link to={`/orders/${o.id}`} className="underline">View order</Link>
        </p>
      )}
    </section>
  );
}
