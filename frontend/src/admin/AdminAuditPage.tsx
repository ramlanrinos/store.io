import { useState } from "react";
import { Link, useSearchParams } from "react-router";
import { formatDate } from "../orders";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import {
  actionsFor, ACTIONS, describeAction, fetchAudit, hasNextPage, SERVICE_LABEL, type AuditSearch, type AuditService,
} from "./adminAudit";

// The URL holds the filters and the page: /admin/audit?service=order&action=ORDER_REFUNDED&page=1
function readSearch(params: URLSearchParams): AuditSearch {
  const page = Number.parseInt(params.get("page") ?? "0", 10);
  return {
    service: params.get("service") ?? undefined,
    action: params.get("action") ?? undefined,
    actor: params.get("actor") ?? undefined,
    page: Number.isFinite(page) && page > 0 ? page : 0,
  };
}

// A read-only page: the log is append-only, so there is nothing to edit or delete here.
export default function AdminAuditPage() {
  const [params, setParams] = useSearchParams();
  const search = readSearch(params);
  const [reload, setReload] = useState(0);
  const log = useRemote((signal) => fetchAudit(search, signal), `${params}|${reload}`);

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

  // Changing the service keeps the action only if that service writes it.
  function changeService(service: string) {
    const keep = search.action && actionsFor(service || undefined).includes(search.action) ? search.action : undefined;
    update({ service: service || undefined, action: keep });
  }

  const result = log.data;
  const missing = result ? (Object.keys(result.services) as AuditService[]).filter((s) => result.services[s] === "UNAVAILABLE") : [];
  const field = "rounded border border-slate-300 px-2 py-1";

  return (
    <section>
      <h2 className="mb-1 text-lg font-medium">Audit log</h2>
      <p className="mb-4 text-sm text-slate-600">What admins did, newest first, from the Auth, Order and Catalog logs. Only the newest entries of each log can be reached.</p>
      <div className="mb-3 flex flex-wrap items-end gap-3 rounded border border-slate-200 bg-white p-3">
        <div>
          <label htmlFor="service" className="mb-1 block text-sm font-medium">Service</label>
          <select id="service" value={search.service ?? ""} onChange={(e) => changeService(e.target.value)} className={field}>
            <option value="">All services</option>
            {(Object.keys(ACTIONS) as AuditService[]).map((s) => <option key={s} value={s}>{SERVICE_LABEL[s]}</option>)}
          </select>
        </div>
        <div>
          <label htmlFor="action" className="mb-1 block text-sm font-medium">Action</label>
          <select id="action" value={search.action ?? ""} onChange={(e) => update({ action: e.target.value })} className={field}>
            <option value="">All actions</option>
            {actionsFor(search.service).map((a) => <option key={a} value={a}>{describeAction(a)}</option>)}
          </select>
        </div>
        {search.actor && (
          <p className="text-sm">
            Actor <span className="font-mono">{search.actor.slice(0, 8)}</span>{" "}
            <button onClick={() => update({ actor: undefined })} className="underline">Clear actor</button>
          </p>
        )}
      </div>

      {missing.length > 0 && (
        <p role="status" className="mb-3 rounded bg-amber-50 px-3 py-2 text-amber-800">
          The {missing.map((s) => SERVICE_LABEL[s]).join(" and ")} log {missing.length === 1 ? "is" : "are"} not available right now, so its entries are missing below.
        </p>
      )}

      {log.error !== undefined && (
        <div>
          <AdminError error={log.error} />
          <button onClick={() => setReload((n) => n + 1)} className="rounded border border-slate-300 px-3 py-1 text-sm">Try again</button>
        </div>
      )}
      {log.error === undefined && !result && <p>Loading…</p>}
      {result && result.items.length === 0 && <p>No audit entries match.</p>}

      {result && result.items.length > 0 && (
        <>
          <div className={`overflow-x-auto rounded border border-slate-200 bg-white ${log.loading ? "opacity-60" : ""}`}>
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50">
                <tr>
                  <th className="px-3 py-2">Time</th>
                  <th className="px-3 py-2">Service</th>
                  <th className="px-3 py-2">Actor</th>
                  <th className="px-3 py-2">Action</th>
                  <th className="px-3 py-2">Target</th>
                  <th className="px-3 py-2">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {result.items.map((e) => (
                  <tr key={`${e.service}-${e.id}`}>
                    <td className="px-3 py-2">{formatDate(e.createdAt)}</td>
                    <td className="px-3 py-2">{SERVICE_LABEL[e.service]}</td>
                    <td className="px-3 py-2">
                      <button onClick={() => update({ actor: e.actorId })} title={e.actorId} className="font-mono text-xs underline">
                        {e.actorId.slice(0, 8)}
                      </button>
                    </td>
                    <td className="px-3 py-2">{describeAction(e.action)}</td>
                    <td className="px-3 py-2">{e.targetType} {e.targetId}</td>
                    <td className="px-3 py-2 text-slate-600">{e.details ?? ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <nav aria-label="Pages" className="mt-3 flex items-center justify-center gap-4 text-sm">
            <button onClick={() => goTo(result.page - 1)} disabled={result.page === 0} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Previous</button>
            <span>Page {result.page + 1}</span>
            <button onClick={() => goTo(result.page + 1)} disabled={!hasNextPage(result)} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Next</button>
          </nav>
        </>
      )}
      <p className="mt-4 text-sm"><Link to="/admin" className="underline">Back to the dashboard</Link></p>
    </section>
  );
}
