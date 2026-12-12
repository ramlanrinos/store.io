import { useState, type FormEvent } from "react";
import { Link, useLocation, useSearchParams } from "react-router";
import { fetchCategories, formatPrice } from "../catalog";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import { ADMIN_PAGE_SIZE, deleteProduct, fetchAdminProducts, restoreProduct, type AdminSearch } from "./adminCatalog";

// The URL holds the search, as on the storefront: /admin/products?q=lamp&active=false&page=1
function readSearch(params: URLSearchParams): AdminSearch {
  const page = Number.parseInt(params.get("page") ?? "0", 10);
  return {
    q: params.get("q") ?? undefined,
    categoryId: params.get("categoryId") ?? undefined,
    active: params.get("active") ?? undefined,
    sort: params.get("sort") ?? "createdAt,desc",
    page: Number.isFinite(page) && page > 0 ? page : 0,
  };
}

export default function AdminProductsPage() {
  const [params, setParams] = useSearchParams();
  const search = readSearch(params);
  const location = useLocation();
  const saved = (location.state as { saved?: string } | null)?.saved;

  const [reload, setReload] = useState(0); // bumped after a delete or restore so the list is loaded again
  const [confirming, setConfirming] = useState<number | null>(null); // the product whose delete is being confirmed
  const [actionError, setActionError] = useState<unknown>(undefined);
  const [notice, setNotice] = useState<string | undefined>(saved);

  const categories = useRemote(fetchCategories, "categories");
  const products = useRemote((signal) => fetchAdminProducts(search, signal), `${params}|${reload}`);

  function update(changes: Record<string, string | undefined>) {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    next.delete("page");
    setParams(next);
  }

  function goToPage(page: number) {
    const next = new URLSearchParams(params);
    if (page > 0) next.set("page", String(page));
    else next.delete("page");
    setParams(next);
  }

  function submitSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    update({ q: String(new FormData(event.currentTarget).get("q") ?? "").trim() });
  }

  async function run(action: () => Promise<unknown>, message: string) {
    setActionError(undefined);
    setNotice(undefined);
    try {
      await action();
      setConfirming(null);
      setNotice(message);
      setReload((n) => n + 1);
    } catch (err) {
      setConfirming(null);
      setActionError(err);
    }
  }

  const result = products.data;
  const field = "rounded border border-slate-300 px-2 py-1";

  return (
    <section>
      <div className="mb-4 flex items-center justify-between">
        <h2 className="text-lg font-medium">Manage products</h2>
        <Link to="/admin/products/new" className="rounded bg-slate-900 px-3 py-1 text-sm text-white">Add product</Link>
      </div>

      {notice && <p role="status" className="mb-3 rounded bg-green-50 px-3 py-2 text-green-800">{notice}</p>}
      {actionError !== undefined && <AdminError error={actionError} />}

      <form key={search.q ?? ""} onSubmit={submitSearch} role="search"
        className="mb-3 flex flex-wrap items-end gap-3 rounded border border-slate-200 bg-white p-3">
        <div>
          <label htmlFor="q" className="mb-1 block text-sm font-medium">Search</label>
          <input id="q" name="q" type="search" defaultValue={search.q ?? ""} maxLength={100} placeholder="Product name" className={`${field} w-48`} />
        </div>
        <button type="submit" className="rounded bg-slate-900 px-3 py-1 text-white">Search</button>
        <div>
          <label htmlFor="category" className="mb-1 block text-sm font-medium">Category</label>
          <select id="category" value={search.categoryId ?? ""} onChange={(e) => update({ categoryId: e.target.value })} className={field}>
            <option value="">All categories</option>
            {categories.data?.map((c) => <option key={c.id} value={String(c.id)}>{c.name}</option>)}
          </select>
        </div>
        <div>
          <label htmlFor="status" className="mb-1 block text-sm font-medium">Status</label>
          <select id="status" value={search.active ?? ""} onChange={(e) => update({ active: e.target.value })} className={field}>
            <option value="">All</option>
            <option value="true">Active</option>
            <option value="false">Inactive</option>
          </select>
        </div>
      </form>

      {products.error !== undefined && <AdminError error={products.error} />}
      {products.loading && !result && products.error === undefined && <p>Loading…</p>}
      {result && result.content.length === 0 && <p>No products match.</p>}

      {result && result.content.length > 0 && (
        <>
          <p className="mb-2 text-sm text-slate-600" aria-live="polite">
            {result.totalElements} {result.totalElements === 1 ? "product" : "products"} · page {result.page + 1} of {result.totalPages}
          </p>
          <div className={`overflow-x-auto rounded border border-slate-200 bg-white ${products.loading ? "opacity-60" : ""}`}>
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50">
                <tr>
                  <th className="px-3 py-2">Name</th>
                  <th className="px-3 py-2">Category</th>
                  <th className="px-3 py-2">Price</th>
                  <th className="px-3 py-2">Stock</th>
                  <th className="px-3 py-2">Status</th>
                  <th className="px-3 py-2"><span className="sr-only">Actions</span></th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {result.content.map((p) => (
                  <tr key={p.id} className={p.active ? "" : "text-slate-500"}>
                    <td className="px-3 py-2">{p.name}</td>
                    <td className="px-3 py-2">{p.categoryName}</td>
                    <td className="px-3 py-2">{formatPrice(p.price)}</td>
                    <td className="px-3 py-2">{p.stockQuantity}</td>
                    <td className="px-3 py-2">
                      <span className={`rounded px-2 py-0.5 text-xs ${p.active ? "bg-green-100 text-green-800" : "bg-slate-200 text-slate-700"}`}>
                        {p.active ? "Active" : "Inactive"}
                      </span>
                    </td>
                    <td className="px-3 py-2 text-right">
                      {confirming === p.id ? (
                        <span role="group" aria-label={`Confirm deleting ${p.name}`}>
                          <span className="mr-2">Hide “{p.name}” from the shop? It can be restored later.</span>
                          <button onClick={() => void run(() => deleteProduct(p.id), `“${p.name}” was deleted.`)}
                            className="mr-2 rounded bg-red-700 px-2 py-1 text-white">Yes, delete</button>
                          <button onClick={() => setConfirming(null)} className="rounded border border-slate-300 px-2 py-1">Cancel</button>
                        </span>
                      ) : (
                        <>
                          <Link to={`/admin/products/${p.id}/edit`} aria-label={`Edit ${p.name}`} className="mr-3 underline">Edit</Link>
                          {p.active ? (
                            <button onClick={() => { setNotice(undefined); setConfirming(p.id); }} aria-label={`Delete ${p.name}`} className="underline">Delete</button>
                          ) : (
                            <button onClick={() => void run(() => restoreProduct(p.id), `“${p.name}” was restored.`)} aria-label={`Restore ${p.name}`} className="underline">Restore</button>
                          )}
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <nav aria-label="Pages" className="mt-4 flex items-center justify-center gap-4">
            <button onClick={() => goToPage(result.page - 1)} disabled={result.page === 0}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Previous</button>
            <button onClick={() => goToPage(result.page + 1)} disabled={result.page + 1 >= result.totalPages}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Next</button>
          </nav>
          <p className="mt-2 text-center text-xs text-slate-500">{ADMIN_PAGE_SIZE} products per page</p>
        </>
      )}
    </section>
  );
}
