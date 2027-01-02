import { useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { formatPrice } from "../catalog";
import { formatDate } from "../orders";
import { StatusBadge } from "../pages/OrderParts";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import { fetchAdminOrders, FILTER_STATUSES, isUserId, type AdminOrderSearch } from "./adminOrders";
import { STATUS_LABEL } from "./adminOverview";

// The URL holds the filters and the page, as on the product admin page: /admin/orders?status=PAID&page=1
function readSearch(params: URLSearchParams): AdminOrderSearch {
  const page = Number.parseInt(params.get("page") ?? "0", 10);
  return {
    status: params.get("status") ?? undefined,
    customerId: params.get("customerId") ?? undefined,
    page: Number.isFinite(page) && page > 0 ? page : 0,
  };
}

export default function AdminOrdersPage() {
  const [params, setParams] = useSearchParams();
  const search = readSearch(params);
  const [customerError, setCustomerError] = useState<string | null>(null);
  const [reload, setReload] = useState(0);
  const orders = useRemote((signal) => fetchAdminOrders(search, signal), `${params}|${reload}`);

  function update(changes: Record<string, string | undefined>) {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    next.delete("page");
    setParams(next);
  }

  function goTo(page: number) {
    const next = new URLSearchParams(params);
    if (page > 0) next.set("page", String(page));
    else next.delete("page");
    setParams(next);
  }

  // A customer id is a UUID. Checking it here only saves a round trip; Order checks it again.
  function submitCustomer(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const value = String(new FormData(e.currentTarget).get("customerId") ?? "").trim();
    if (value && !isUserId(value)) {
      setCustomerError("A customer id looks like 123e4567-e89b-12d3-a456-426614174000.");
      return;
    }
    setCustomerError(null);
    update({ customerId: value || undefined });
  }

  const result = orders.data;
  const field = "rounded border border-slate-300 px-2 py-1";

  return (
    <section>
      <h2 className="mb-4 text-lg font-medium">Orders</h2>
      <div className="mb-3 flex flex-wrap items-end gap-3 rounded border border-slate-200 bg-white p-3">
        <div>
          <label htmlFor="status" className="mb-1 block text-sm font-medium">Status</label>
          <select id="status" value={search.status ?? ""} onChange={(e) => update({ status: e.target.value })} className={field}>
            <option value="">All statuses</option>
            {FILTER_STATUSES.map((s) => <option key={s} value={s}>{STATUS_LABEL[s]}</option>)}
          </select>
        </div>
        <form key={search.customerId ?? ""} onSubmit={submitCustomer} className="flex items-end gap-2">
          <div>
            <label htmlFor="customerId" className="mb-1 block text-sm font-medium">Customer id</label>
            <input id="customerId" name="customerId" defaultValue={search.customerId ?? ""} maxLength={36} className={`${field} w-80 font-mono text-xs`} />
          </div>
          <button type="submit" className="rounded bg-slate-900 px-3 py-1 text-white">Filter</button>
        </form>
      </div>
      {customerError && <p role="alert" className="mb-3 text-red-700">{customerError}</p>}

      {orders.error !== undefined && (
        <div>
          <AdminError error={orders.error} />
          <button onClick={() => setReload((n) => n + 1)} className="rounded border border-slate-300 px-3 py-1 text-sm">Try again</button>
        </div>
      )}
      {orders.error === undefined && !result && <p>Loading…</p>}
      {result && result.content.length === 0 && <p>No orders match.</p>}

      {result && result.content.length > 0 && (
        <>
          <p className="mb-2 text-sm text-slate-600" aria-live="polite">
            {result.totalElements} {result.totalElements === 1 ? "order" : "orders"} · page {result.page + 1} of {result.totalPages}
          </p>
          <div className={`overflow-x-auto rounded border border-slate-200 bg-white ${orders.loading ? "opacity-60" : ""}`}>
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50">
                <tr>
                  <th className="px-3 py-2">Order</th>
                  <th className="px-3 py-2">Status</th>
                  <th className="px-3 py-2">Total</th>
                  <th className="px-3 py-2">Placed</th>
                  <th className="px-3 py-2">Customer</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {result.content.map((o) => (
                  <tr key={o.id}>
                    <td className="px-3 py-2"><Link to={`/admin/orders/${o.id}`} className="font-medium underline">Order #{o.id}</Link></td>
                    <td className="px-3 py-2"><StatusBadge status={o.status} /></td>
                    <td className="px-3 py-2">{formatPrice(o.total)}</td>
                    <td className="px-3 py-2">{formatDate(o.createdAt)}</td>
                    <td className="px-3 py-2 font-mono text-xs">{o.customerId.slice(0, 8)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <nav aria-label="Pages" className="mt-3 flex items-center justify-center gap-4 text-sm">
            <button onClick={() => goTo(result.page - 1)} disabled={result.page === 0} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Previous</button>
            <span>Page {result.page + 1} of {Math.max(result.totalPages, 1)}</span>
            <button onClick={() => goTo(result.page + 1)} disabled={result.page + 1 >= result.totalPages} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Next</button>
          </nav>
        </>
      )}
    </section>
  );
}
