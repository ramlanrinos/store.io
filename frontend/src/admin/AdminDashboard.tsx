import { useState } from "react";
import { Link } from "react-router";
import { formatPrice } from "../catalog";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import {
  fetchDashboard, PERIODS, STATUS_LABEL, STATUS_ORDER, type Dashboard, type Part, type Period,
} from "./adminOverview";

const UNAVAILABLE = "This part is not available right now. The rest of the dashboard is still correct.";

// One box of the dashboard. A part the BFF marks unavailable gets a clear message instead of an empty box.
function Card<T>({ title, part, children }: { title: string; part: Part<T>; children: (data: T) => React.ReactNode }) {
  return (
    <section aria-label={title} className="rounded border border-slate-200 bg-white p-4">
      <h3 className="mb-2 font-medium">{title}</h3>
      {part.status === "OK" ? children(part.data) : <p role="status" className="text-amber-700">{UNAVAILABLE}</p>}
    </section>
  );
}

// Every value below was sent by the backend; this page only shows it (money is formatted, never calculated).
function Content({ data }: { data: Dashboard }) {
  return (
    <div className="grid gap-4 md:grid-cols-2">
      <Card title="Orders" part={data.orders}>
        {(o) => (
          <>
            <p className="mb-2">{o.totalOrders} orders</p>
            <ul className="text-sm">
              {STATUS_ORDER.map((s) => (
                <li key={s} className="flex justify-between"><span>{STATUS_LABEL[s]}</span><span>{o.ordersByStatus[s]}</span></li>
              ))}
            </ul>
          </>
        )}
      </Card>
      <Card title="Revenue" part={data.orders}>
        {(o) => (
          <dl className="text-sm">
            <div className="flex justify-between"><dt>Gross</dt><dd>{formatPrice(o.revenue.gross)}</dd></div>
            <div className="flex justify-between"><dt>Refunded</dt><dd>{formatPrice(o.revenue.refunded)}</dd></div>
            <div className="flex justify-between font-semibold"><dt>Net</dt><dd>{formatPrice(o.revenue.net)}</dd></div>
          </dl>
        )}
      </Card>
      <Card title="Customers" part={data.customers}>
        {(c) => (
          <dl className="text-sm">
            <div className="flex justify-between"><dt>Total</dt><dd>{c.total}</dd></div>
            <div className="flex justify-between"><dt>Active</dt><dd>{c.active}</dd></div>
            <div className="flex justify-between"><dt>Locked</dt><dd>{c.locked}</dd></div>
            <div className="flex justify-between"><dt>Registered in the last 7 days</dt><dd>{c.registeredLast7Days}</dd></div>
          </dl>
        )}
      </Card>
      <Card title="Low stock" part={data.lowStock}>
        {(s) => (
          <>
            <p className="mb-2">{s.count} {s.count === 1 ? "product is" : "products are"} running low.</p>
            <Link to="/admin/low-stock" className="text-sm underline">View low-stock products</Link>
          </>
        )}
      </Card>
    </div>
  );
}

export default function AdminDashboard() {
  const [period, setPeriod] = useState<Period>("ALL");
  const [reload, setReload] = useState(0);
  const dash = useRemote((signal) => fetchDashboard(period, signal), `${period}|${reload}`);

  return (
    <section>
      <div className="mb-4 flex items-center justify-between">
        <h2 className="text-lg font-medium">Dashboard</h2>
        <label className="text-sm">
          Period{" "}
          <select
            value={period}
            onChange={(e) => setPeriod(e.target.value as Period)}
            className="rounded border border-slate-300 px-2 py-1"
          >
            {PERIODS.map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}
          </select>
        </label>
      </div>
      {dash.error !== undefined && (
        <div>
          <AdminError error={dash.error} />
          <button onClick={() => setReload((n) => n + 1)} className="rounded border border-slate-300 px-3 py-1 text-sm">
            Try again
          </button>
        </div>
      )}
      {dash.error === undefined && !dash.data && <p>Loading…</p>}
      {dash.error === undefined && dash.data && (
        <div aria-busy={dash.loading}>
          <Content data={dash.data} />
        </div>
      )}
    </section>
  );
}
