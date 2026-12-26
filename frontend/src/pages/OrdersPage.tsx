import { Link, useSearchParams } from "react-router";
import { formatPrice } from "../catalog";
import { describeOrderError, fetchOrders, formatDate } from "../orders";
import { useRemote } from "../useRemote";
import { StatusBadge } from "./OrderParts";

export default function OrdersPage() {
  const [params, setParams] = useSearchParams();
  const parsed = Number.parseInt(params.get("page") ?? "0", 10);
  const page = Number.isFinite(parsed) && parsed > 0 ? parsed : 0;
  const orders = useRemote((signal) => fetchOrders(page, signal), String(page));

  function goTo(next: number) {
    const q = new URLSearchParams(params);
    if (next > 0) q.set("page", String(next));
    else q.delete("page");
    setParams(q);
  }

  if (orders.error !== undefined) return <p role="alert" className="text-red-700">{describeOrderError(orders.error)}</p>;
  if (!orders.data) return <p>Loading your orders…</p>;

  const result = orders.data;
  return (
    <section>
      <h2 className="mb-3 text-xl font-semibold">My orders</h2>
      {result.content.length === 0 ? (
        <>
          <p className="mb-3">You have not placed any orders yet.</p>
          <Link to="/" className="underline">Browse products</Link>
        </>
      ) : (
        <>
          <ul className="divide-y divide-slate-200 rounded border border-slate-200 bg-white">
            {result.content.map((o) => (
              <li key={o.id} className="flex flex-wrap items-center justify-between gap-3 p-3">
                <Link to={`/orders/${o.id}`} className="font-medium underline">Order #{o.id}</Link>
                <span className="text-sm text-slate-500">{formatDate(o.createdAt)}</span>
                <StatusBadge status={o.status} />
                <span className="w-28 text-right font-semibold">{formatPrice(o.total)}</span>
              </li>
            ))}
          </ul>
          <nav aria-label="Pages" className="mt-4 flex items-center justify-center gap-4">
            <button onClick={() => goTo(result.page - 1)} disabled={result.page === 0}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Previous</button>
            <span className="text-sm">Page {result.page + 1} of {Math.max(result.totalPages, 1)}</span>
            <button onClick={() => goTo(result.page + 1)} disabled={result.page + 1 >= result.totalPages}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Next</button>
          </nav>
        </>
      )}
    </section>
  );
}
