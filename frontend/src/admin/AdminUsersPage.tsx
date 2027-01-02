import { useState } from "react";
import { Link, useSearchParams } from "react-router";
import { useAuth } from "../auth/AuthContext";
import { formatDate } from "../orders";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import { isSessionError } from "./adminCatalog";
import {
  availableAction, describeUserError, fetchAdminUsers, ROLE_LABEL, runUserAction, STATUS_LABEL, type AdminUser,
  type AdminUserSearch, type UserAction,
} from "./adminUsers";

// The URL holds the filters and the page: /admin/users?status=LOCKED&page=1
function readSearch(params: URLSearchParams): AdminUserSearch {
  const page = Number.parseInt(params.get("page") ?? "0", 10);
  return {
    role: params.get("role") ?? undefined,
    status: params.get("status") ?? undefined,
    page: Number.isFinite(page) && page > 0 ? page : 0,
  };
}

const QUESTION: Record<UserAction, string> = {
  lock: "Lock this account? They can no longer log in. A token that was already issued keeps working until it expires.",
  unlock: "Unlock this account? They can log in again.",
};

export default function AdminUsersPage() {
  const { user: me } = useAuth();
  const [params, setParams] = useSearchParams();
  const search = readSearch(params);
  const [reload, setReload] = useState(0);
  const users = useRemote((signal) => fetchAdminUsers(search, signal), `${params}|${reload}`);
  const [confirming, setConfirming] = useState<{ user: AdminUser; action: UserAction } | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [failure, setFailure] = useState<unknown>(undefined);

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

  async function run(target: AdminUser, action: UserAction) {
    setBusy(true);
    setFailure(undefined);
    setNotice(null);
    try {
      await runUserAction(target.id, action);
      setNotice(`${target.email} is now ${action === "lock" ? "locked" : "active"}.`);
    } catch (err) {
      setFailure(err);
    } finally {
      setConfirming(null);
      setBusy(false);
      setReload((n) => n + 1); // the list shows what Auth holds, whatever happened
    }
  }

  const result = users.data;
  const field = "rounded border border-slate-300 px-2 py-1";

  return (
    <section>
      <h2 className="mb-4 text-lg font-medium">Users</h2>
      <div className="mb-3 flex flex-wrap items-end gap-3 rounded border border-slate-200 bg-white p-3">
        <div>
          <label htmlFor="role" className="mb-1 block text-sm font-medium">Role</label>
          <select id="role" value={search.role ?? ""} onChange={(e) => update({ role: e.target.value })} className={field}>
            <option value="">All roles</option>
            <option value="CUSTOMER">Customer</option>
            <option value="ADMIN">Admin</option>
          </select>
        </div>
        <div>
          <label htmlFor="status" className="mb-1 block text-sm font-medium">Status</label>
          <select id="status" value={search.status ?? ""} onChange={(e) => update({ status: e.target.value })} className={field}>
            <option value="">All statuses</option>
            <option value="ACTIVE">Active</option>
            <option value="LOCKED">Locked</option>
          </select>
        </div>
      </div>

      {notice && <p role="status" className="mb-3 rounded bg-green-50 px-3 py-2 text-green-800">{notice}</p>}
      {failure !== undefined && (
        <p role="alert" className="mb-3 text-red-700">
          {describeUserError(failure)} {isSessionError(failure) && <Link to="/login" className="underline">Log in</Link>}
        </p>
      )}

      {users.error !== undefined && (
        <div>
          <AdminError error={users.error} />
          <button onClick={() => setReload((n) => n + 1)} className="rounded border border-slate-300 px-3 py-1 text-sm">Try again</button>
        </div>
      )}
      {users.error === undefined && !result && <p>Loading…</p>}
      {result && result.items.length === 0 && <p>No users match.</p>}

      {result && result.items.length > 0 && (
        <>
          <p className="mb-2 text-sm text-slate-600" aria-live="polite">
            {result.totalItems} {result.totalItems === 1 ? "user" : "users"} · page {result.page + 1} of {result.totalPages}
          </p>
          <div className={`overflow-x-auto rounded border border-slate-200 bg-white ${users.loading ? "opacity-60" : ""}`}>
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50">
                <tr>
                  <th className="px-3 py-2">Email</th>
                  <th className="px-3 py-2">Role</th>
                  <th className="px-3 py-2">Status</th>
                  <th className="px-3 py-2">Registered</th>
                  <th className="px-3 py-2"><span className="sr-only">Actions</span></th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {result.items.map((u) => {
                  const action = availableAction(u, me?.id);
                  const asking = confirming?.user.id === u.id ? confirming.action : null;
                  return (
                    <tr key={u.id}>
                      <td className="px-3 py-2">{u.email}</td>
                      <td className="px-3 py-2">{ROLE_LABEL[u.role]}</td>
                      <td className="px-3 py-2">
                        <span className={`rounded px-2 py-0.5 text-xs ${u.status === "ACTIVE" ? "bg-green-100 text-green-800" : "bg-red-100 text-red-800"}`}>
                          {STATUS_LABEL[u.status]}
                        </span>
                      </td>
                      <td className="px-3 py-2">{formatDate(u.createdAt)}</td>
                      <td className="px-3 py-2 text-right">
                        {asking ? (
                          <span role="group" aria-label={`Confirm ${asking} ${u.email}`}>
                            <span className="mr-2">{QUESTION[asking]}</span>
                            <button onClick={() => void run(u, asking)} disabled={busy}
                              className="mr-2 rounded bg-red-700 px-3 py-1 text-white disabled:opacity-50">
                              {asking === "lock" ? "Yes, lock" : "Yes, unlock"}
                            </button>
                            <button onClick={() => setConfirming(null)} disabled={busy} className="rounded border border-slate-300 px-3 py-1">Cancel</button>
                          </span>
                        ) : (
                          action && (
                            <button onClick={() => { setFailure(undefined); setNotice(null); setConfirming({ user: u, action }); }}
                              className="rounded border border-slate-300 px-3 py-1">
                              {action === "lock" ? "Lock" : "Unlock"} {u.email}
                            </button>
                          )
                        )}
                      </td>
                    </tr>
                  );
                })}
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
