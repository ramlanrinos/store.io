import { useState } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api";
import { cancelOrder, describeOrderError, fetchOrder, formatDate, type Order } from "../orders";
import { useRemote } from "../useRemote";
import { OrderBody, StatusBadge } from "./OrderParts";

function NotFound() {
  return (
    <section>
      <h2 className="mb-2 text-lg font-medium">Order not found</h2>
      <p className="mb-4">This order does not exist, or it is not yours.</p>
      <Link to="/orders" className="underline">My orders</Link>
    </section>
  );
}

export default function OrderDetailPage() {
  const { id = "" } = useParams();
  const validId = /^\d+$/.test(id); // anything else cannot be an order: no request is made
  const order = useRemote((signal) => (validId ? fetchOrder(id, signal) : Promise.reject(new ApiError(404, {}))), id);
  const [updated, setUpdated] = useState<Order | null>(null); // the order as the backend sent it after a cancel
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (order.error instanceof ApiError && order.error.status === 404) return <NotFound />;
  if (order.error !== undefined) return <p role="alert" className="text-red-700">{describeOrderError(order.error)}</p>;
  if (!order.data) return <p>Loading…</p>;

  const o = updated && updated.id === order.data.id ? updated : order.data;

  async function onCancel() {
    setBusy(true);
    setError(null);
    try {
      setUpdated(await cancelOrder(o.id));
      setConfirming(false);
    } catch (err) {
      setError(describeOrderError(err));
      setConfirming(false);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section>
      <Link to="/orders" className="mb-4 inline-block text-sm underline">← My orders</Link>
      <h2 className="mb-1 text-xl font-semibold">Order #{o.id}</h2>
      <p className="mb-4 flex items-center gap-2 text-slate-600">{formatDate(o.createdAt)} <StatusBadge status={o.status} /></p>
      <OrderBody order={o} />
      {error && <p role="alert" className="mt-4 text-red-700">{error}</p>}
      {(o.status === "PENDING_PAYMENT" || o.status === "PAID") && (
        <div className="mt-4">
          {confirming ? (
            <span role="group" aria-label="Confirm cancelling this order">
              <span className="mr-2">Cancel this order? The items go back into stock.</span>
              <button onClick={() => void onCancel()} disabled={busy} className="mr-2 rounded bg-red-700 px-3 py-1 text-white disabled:opacity-50">Yes, cancel order</button>
              <button onClick={() => setConfirming(false)} disabled={busy} className="rounded border border-slate-300 px-3 py-1">Keep order</button>
            </span>
          ) : (
            <button onClick={() => { setError(null); setConfirming(true); }} className="rounded border border-slate-300 px-3 py-1">Cancel order</button>
          )}
        </div>
      )}
    </section>
  );
}
