import { useState } from "react";
import { Link } from "react-router";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import { fetchLowStock, LOW_STOCK_THRESHOLD } from "./adminOverview";

// Active products with few items left. Stock numbers come from Catalog; each row links to the product's edit page.
export default function LowStockPage() {
  const [page, setPage] = useState(0);
  const [reload, setReload] = useState(0);
  const list = useRemote((signal) => fetchLowStock(page, signal), `${page}|${reload}`);

  return (
    <section>
      <h2 className="mb-1 text-lg font-medium">Low stock</h2>
      <p className="mb-4 text-sm text-slate-600">
        Active products with {LOW_STOCK_THRESHOLD} or fewer items left. <Link to="/admin" className="underline">Back to the dashboard</Link>
      </p>
      {list.error !== undefined && (
        <div>
          <AdminError error={list.error} />
          <button onClick={() => setReload((n) => n + 1)} className="rounded border border-slate-300 px-3 py-1 text-sm">
            Try again
          </button>
        </div>
      )}
      {list.error === undefined && !list.data && <p>Loading…</p>}
      {list.error === undefined && list.data && list.data.content.length === 0 && <p>No product is running low.</p>}
      {list.error === undefined && list.data && list.data.content.length > 0 && (
        <>
          <table className="w-full text-left text-sm">
            <thead>
              <tr><th className="py-1">Product</th><th>Category</th><th>In stock</th><th /></tr>
            </thead>
            <tbody>
              {list.data.content.map((p) => (
                <tr key={p.id} className="border-t border-slate-200">
                  <td className="py-1">{p.name}</td>
                  <td>{p.categoryName}</td>
                  <td>{p.stockQuantity}</td>
                  <td><Link to={`/admin/products/${p.id}/edit`} className="underline">Edit {p.name}</Link></td>
                </tr>
              ))}
            </tbody>
          </table>
          <nav aria-label="Pages" className="mt-3 flex items-center gap-3 text-sm">
            <button disabled={page === 0} onClick={() => setPage(page - 1)} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-50">Previous</button>
            <span>Page {list.data.page + 1} of {Math.max(list.data.totalPages, 1)}</span>
            <button disabled={page + 1 >= list.data.totalPages} onClick={() => setPage(page + 1)} className="rounded border border-slate-300 px-3 py-1 disabled:opacity-50">Next</button>
          </nav>
        </>
      )}
    </section>
  );
}
