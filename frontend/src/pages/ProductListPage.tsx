import { type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { describeError } from "../api";
import { fetchCategories, fetchProducts, type ProductSearch } from "../catalog";
import { useRemote } from "../useRemote";
import ProductCard from "./ProductCard";

const SORTS = [
  { value: "createdAt,desc", label: "Newest" },
  { value: "price,asc", label: "Price: low to high" },
  { value: "price,desc", label: "Price: high to low" },
  { value: "name,asc", label: "Name: A to Z" },
];
const DEFAULT_SORT = SORTS[0]!.value;

// The URL is the single source of truth for the search: /?q=mouse&categoryId=1&sort=price,asc&page=2.
// Back, forward, refresh and shared links all work because nothing important lives only in component state.
function readSearch(params: URLSearchParams): ProductSearch {
  const page = Number.parseInt(params.get("page") ?? "0", 10);
  return {
    q: params.get("q") ?? undefined,
    categoryId: params.get("categoryId") ?? undefined,
    minPrice: params.get("minPrice") ?? undefined,
    maxPrice: params.get("maxPrice") ?? undefined,
    sort: params.get("sort") ?? DEFAULT_SORT,
    page: Number.isFinite(page) && page > 0 ? page : 0,
  };
}

export default function ProductListPage() {
  const [params, setParams] = useSearchParams();
  const search = readSearch(params);
  const categories = useRemote(fetchCategories, "categories");
  const products = useRemote((signal) => fetchProducts(search, signal), params.toString());

  // Any change of filter or sort goes back to the first page.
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

  function submitFilters(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    update({
      q: String(form.get("q") ?? "").trim(),
      minPrice: String(form.get("minPrice") ?? "").trim(),
      maxPrice: String(form.get("maxPrice") ?? "").trim(),
    });
  }

  const filtered = Boolean(search.q || search.categoryId || search.minPrice || search.maxPrice);
  const result = products.data;
  const field = "rounded border border-slate-300 px-2 py-1";

  return (
    <section>
      <h2 className="mb-4 text-lg font-medium">Products</h2>

      {/* key: when the URL changes (for example "Clear filters") the form fields start again from the URL values */}
      <form key={`${search.q}|${search.minPrice}|${search.maxPrice}`} onSubmit={submitFilters} role="search"
        className="mb-4 flex flex-wrap items-end gap-3 rounded border border-slate-200 bg-white p-3">
        <div>
          <label htmlFor="q" className="mb-1 block text-sm font-medium">Search</label>
          <input id="q" name="q" type="search" defaultValue={search.q ?? ""} maxLength={100} placeholder="Product name" className={`${field} w-48`} />
        </div>
        <div>
          <label htmlFor="minPrice" className="mb-1 block text-sm font-medium">Min price (LKR)</label>
          <input id="minPrice" name="minPrice" type="number" min="0" step="0.01" defaultValue={search.minPrice ?? ""} className={`${field} w-28`} />
        </div>
        <div>
          <label htmlFor="maxPrice" className="mb-1 block text-sm font-medium">Max price (LKR)</label>
          <input id="maxPrice" name="maxPrice" type="number" min="0" step="0.01" defaultValue={search.maxPrice ?? ""} className={`${field} w-28`} />
        </div>
        <button type="submit" className="rounded bg-slate-900 px-3 py-1 text-white">Apply</button>
        {filtered && <Link to="/" className="py-1 text-sm underline">Clear filters</Link>}
      </form>

      <div className="mb-4 flex flex-wrap gap-3">
        <div>
          <label htmlFor="category" className="mr-2 text-sm font-medium">Category</label>
          <select id="category" value={search.categoryId ?? ""} onChange={(e) => update({ categoryId: e.target.value })} className={field}>
            <option value="">All categories</option>
            {categories.data?.map((c) => <option key={c.id} value={String(c.id)}>{c.name}</option>)}
          </select>
        </div>
        <div>
          <label htmlFor="sort" className="mr-2 text-sm font-medium">Sort by</label>
          <select id="sort" value={search.sort} onChange={(e) => update({ sort: e.target.value === DEFAULT_SORT ? undefined : e.target.value })} className={field}>
            {SORTS.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
          </select>
        </div>
      </div>

      {products.error !== undefined && <p role="alert" className="text-red-700">{describeError(products.error)}</p>}
      {products.loading && !result && products.error === undefined && <p>Loading…</p>}

      {result && result.content.length === 0 && <p>No products match your search.</p>}
      {result && result.content.length > 0 && (
        <>
          <p className="mb-2 text-sm text-slate-600" aria-live="polite">
            {result.totalElements} {result.totalElements === 1 ? "product" : "products"} · page {result.page + 1} of {result.totalPages}
          </p>
          <ul className={`grid grid-cols-2 gap-4 md:grid-cols-3 lg:grid-cols-4 ${products.loading ? "opacity-60" : ""}`}>
            {result.content.map((p) => <ProductCard key={p.id} product={p} />)}
          </ul>
          <nav aria-label="Pages" className="mt-6 flex items-center justify-center gap-4">
            <button onClick={() => goToPage(result.page - 1)} disabled={result.page === 0}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Previous</button>
            <button onClick={() => goToPage(result.page + 1)} disabled={result.page + 1 >= result.totalPages}
              className="rounded border border-slate-300 px-3 py-1 disabled:opacity-40">Next</button>
          </nav>
        </>
      )}
    </section>
  );
}
