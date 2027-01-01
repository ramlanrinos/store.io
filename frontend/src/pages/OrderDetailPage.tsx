import { useState } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api";
import { formatPrice } from "../catalog";
import { cancelOrder, describeOrderError, fetchOrder, fetchTransactions, formatDate, type Order } from "../orders";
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

// The history of the order's live payment (a charge, and a refund after a cancel). Declined attempts are not stored
// on the order, so they do not appear here.
function Transactions({ paymentId, status }: { paymentId: number; status: string }) {
  const list = useRemote((signal) => fetchTransactions(paymentId, signal), `${paymentId}-${status}`);
  if (list.error !== undefined) return <p className="mt-4 text-sm text-slate-600">The payment history is not available right now.</p>;
  if (!list.data) return <p className="mt-4 text-sm text-slate-600">Loading the payment history…</p>;
  return (
    <div className="mt-4 rounded border border-slate-200 bg-white p-3 text-sm">
      <h3 className="mb-1 font-medium">Payment history</h3>
      <ul className="divide-y divide-slate-100">
        {list.data.map((t) => (
          <li key={t.id} className="flex flex-wrap justify-between gap-2 py-1">
            <span>{t.type === "REFUND" ? "Refund" : "Payment"} · {t.outcome.toLowerCase()}</span>
            <span>{formatPrice(t.amount)} · {formatDate(t.createdAt)}</span>
          </li>
        ))}
      </ul>
    </div>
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
  // Cancelling a paid order refunds it (Order does the refund first). That still works while the order is being
  // processed, but not once it has shipped (ADR-0010).
  const refund = o.status === "PAID" || o.status === "PROCESSING";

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
      {o.status === "PENDING_PAYMENT" && o.paymentPending && (
        <p className="mt-4 text-slate-700">A payment is in progress. It will be updated here when the result arrives.</p>
      )}
      {o.status === "PENDING_PAYMENT" && !o.paymentPending && (
        <p className="mt-4">
          {o.failedAttempts > 0 && <span className="mr-2 text-red-700">{o.failedAttempts} payment attempt(s) declined.</span>}
          <Link to={`/orders/${o.id}/pay`} className="underline">Pay now</Link>
        </p>
      )}
      {o.paymentId !== null && <Transactions paymentId={o.paymentId} status={o.status} />}
      {error && <p role="alert" className="mt-4 text-red-700">{error}</p>}
      {o.status === "SHIPPED" && (
        <p className="mt-4 text-slate-700">Your order is on its way. It can no longer be cancelled or refunded.</p>
      )}
      {((o.status === "PENDING_PAYMENT" && !o.paymentPending) || refund) && (
        <div className="mt-4">
          {confirming ? (
            <span role="group" aria-label={refund ? "Confirm refunding this order" : "Confirm cancelling this order"}>
              <span className="mr-2">
                {refund ? "Refund this order? You get your money back and the items go back into stock." : "Cancel this order? The items go back into stock."}
              </span>
              <button onClick={() => void onCancel()} disabled={busy} className="mr-2 rounded bg-red-700 px-3 py-1 text-white disabled:opacity-50">
                {refund ? "Yes, refund order" : "Yes, cancel order"}
              </button>
              <button onClick={() => setConfirming(false)} disabled={busy} className="rounded border border-slate-300 px-3 py-1">Keep order</button>
            </span>
          ) : (
            <button onClick={() => { setError(null); setConfirming(true); }} className="rounded border border-slate-300 px-3 py-1">
              {refund ? "Refund order" : "Cancel order"}
            </button>
          )}
        </div>
      )}
    </section>
  );
}
