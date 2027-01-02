import { useState } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api";
import { formatDate } from "../orders";
import { OrderBody, StatusBadge } from "../pages/OrderParts";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import {
  canRefund, describeAdminOrderError, fetchAdminOrder, NEXT_STEP, runOrderAction, type AdminOrder, type OrderAction,
} from "./adminOrders";
import { isSessionError } from "./adminCatalog";

// One order as Order sends it, with a button for the one valid next step and a refund (after a confirmation).
// Which moves are allowed is Order's rule: a button is only a convenience and Order still answers 409 to a wrong move.
export default function AdminOrderDetailPage() {
  const { id = "" } = useParams();
  const validId = /^\d+$/.test(id); // anything else cannot be an order: no request is made
  const [reload, setReload] = useState(0);
  const loaded = useRemote(
    (signal) => (validId ? fetchAdminOrder(id, signal) : Promise.reject(new ApiError(404, {}))),
    `${id}|${reload}`,
  );
  const [updated, setUpdated] = useState<AdminOrder | null>(null); // the order as Order sent it after an action
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<unknown>(undefined);

  if (loaded.error !== undefined) {
    return (
      <div>
        <p role="alert" className="text-red-700">{describeAdminOrderError(loaded.error)}</p>
        <p className="mt-2 text-sm">
          {isSessionError(loaded.error) && <Link to="/login" className="mr-3 underline">Log in</Link>}
          <Link to="/admin/orders" className="underline">Back to orders</Link>
        </p>
      </div>
    );
  }
  if (!loaded.data) return <p>Loading…</p>;

  const view = updated && updated.order.id === loaded.data.order.id ? updated : loaded.data;
  const o = view.order;
  const next = NEXT_STEP[o.status];

  async function run(action: OrderAction) {
    setBusy(true);
    setFailure(undefined);
    try {
      setUpdated(await runOrderAction(o.id, action));
    } catch (err) {
      setFailure(err);
      // The order may have been moved by someone else: load it again so the buttons match what Order holds.
      setUpdated(null);
      setReload((n) => n + 1);
    } finally {
      setConfirming(false);
      setBusy(false);
    }
  }

  return (
    <section>
      <Link to="/admin/orders" className="mb-4 inline-block text-sm underline">← Orders</Link>
      <h2 className="mb-1 text-xl font-semibold">Order #{o.id}</h2>
      <p className="mb-1 flex items-center gap-2 text-slate-600">{formatDate(o.createdAt)} <StatusBadge status={o.status} /></p>
      <p className="mb-4 text-sm text-slate-600">
        Customer <span className="font-mono">{view.customerId}</span>{" "}
        <Link to={`/admin/orders?customerId=${view.customerId}`} className="underline">Show this customer's orders</Link>
        {o.paymentId !== null && <> · Payment #{o.paymentId}</>}
      </p>
      <OrderBody order={o} />

      {view.refundInProgress && (
        <p role="status" className="mt-4 rounded bg-amber-50 px-3 py-2 text-amber-800">
          A refund is in progress for this order. It cannot be moved until the refund has finished.
        </p>
      )}
      {failure !== undefined && (
        <p role="alert" className="mt-4 text-red-700">
          {describeAdminOrderError(failure)}{" "}
          {isSessionError(failure) && <Link to="/login" className="underline">Log in</Link>}
        </p>
      )}

      <div className="mt-4 flex flex-wrap items-center gap-3">
        {next && !view.refundInProgress && (
          <button onClick={() => void run(next.action)} disabled={busy} className="rounded bg-slate-900 px-3 py-1 text-white disabled:opacity-50">
            {next.label}
          </button>
        )}
        {canRefund(o.status) &&
          (confirming ? (
            <span role="group" aria-label="Confirm refunding this order">
              <span className="mr-2">Refund this order? The customer gets the money back and the items go back into stock.</span>
              <button onClick={() => void run("refund")} disabled={busy} className="mr-2 rounded bg-red-700 px-3 py-1 text-white disabled:opacity-50">
                Yes, refund order
              </button>
              <button onClick={() => setConfirming(false)} disabled={busy} className="rounded border border-slate-300 px-3 py-1">Keep order</button>
            </span>
          ) : (
            <button onClick={() => { setFailure(undefined); setConfirming(true); }} disabled={busy} className="rounded border border-slate-300 px-3 py-1">
              Refund order
            </button>
          ))}
      </div>
    </section>
  );
}
