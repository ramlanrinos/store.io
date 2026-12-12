import { useState, type FormEvent } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { ApiError } from "../api";
import { fetchCategories } from "../catalog";
import { useRemote } from "../useRemote";
import AdminError from "./AdminError";
import {
  createProduct, emptyForm, fetchAdminProduct, formFromProduct, toPayload, updateProduct, validateForm,
  type FormErrors, type ProductForm,
} from "./adminCatalog";

// One form for both "Add product" and "Edit product". The checks here are a convenience; Catalog checks again, and
// anything it rejects is shown next to the field it names.
function ProductFormView({ id, initial }: { id?: string; initial: ProductForm }) {
  const navigate = useNavigate();
  const categories = useRemote(fetchCategories, "categories");
  const [form, setForm] = useState<ProductForm>(initial);
  const [errors, setErrors] = useState<FormErrors>({});
  const [failure, setFailure] = useState<unknown>(undefined);
  const [busy, setBusy] = useState(false);

  const set = <K extends keyof ProductForm>(key: K, value: ProductForm[K]) => setForm((f) => ({ ...f, [key]: value }));

  async function submit(event: FormEvent) {
    event.preventDefault();
    setFailure(undefined);
    const found = validateForm(form);
    setErrors(found);
    if (Object.keys(found).length > 0) return; // an obvious mistake: no request is sent
    setBusy(true);
    try {
      const payload = toPayload(form);
      if (id) await updateProduct(id, payload);
      else await createProduct(payload);
      navigate("/admin/products", { state: { saved: "Product saved." } });
    } catch (err) {
      // Catalog's own field errors go next to their fields; anything else is shown at the top.
      const serverErrors = err instanceof ApiError ? err.problem.errors : undefined;
      if (serverErrors?.length) {
        const next: FormErrors = {};
        for (const e of serverErrors) {
          if (e.field && e.field in emptyForm && e.message) next[e.field as keyof ProductForm] = e.message;
        }
        setErrors(next);
        if (Object.keys(next).length === 0) setFailure(err);
      } else {
        setFailure(err);
      }
    } finally {
      setBusy(false);
    }
  }

  const input = "w-full rounded border border-slate-300 px-3 py-2";
  const problem = (key: keyof ProductForm) =>
    errors[key] ? <p id={`${key}-error`} className="mt-1 text-sm text-red-700">{errors[key]}</p> : null;
  const aria = (key: keyof ProductForm) => ({ "aria-invalid": errors[key] ? true : undefined, "aria-describedby": errors[key] ? `${key}-error` : undefined });

  return (
    <section className="mx-auto max-w-2xl">
      <Link to="/admin/products" className="mb-4 inline-block text-sm underline">← Back to products</Link>
      <h2 className="mb-4 text-lg font-medium">{id ? "Edit product" : "Add product"}</h2>
      {failure !== undefined && <AdminError error={failure} />}
      <form onSubmit={(e) => void submit(e)} noValidate className="space-y-4 rounded border border-slate-200 bg-white p-4">
        <div>
          <label htmlFor="categoryId" className="mb-1 block text-sm font-medium">Category</label>
          <select id="categoryId" value={form.categoryId} onChange={(e) => set("categoryId", e.target.value)} className={input} {...aria("categoryId")}>
            <option value="">Choose a category</option>
            {categories.data?.map((c) => <option key={c.id} value={String(c.id)}>{c.name}</option>)}
          </select>
          {problem("categoryId")}
        </div>
        <div>
          <label htmlFor="name" className="mb-1 block text-sm font-medium">Name</label>
          <input id="name" value={form.name} onChange={(e) => set("name", e.target.value)} className={input} {...aria("name")} />
          {problem("name")}
        </div>
        <div>
          <label htmlFor="description" className="mb-1 block text-sm font-medium">Description</label>
          <textarea id="description" rows={4} value={form.description} onChange={(e) => set("description", e.target.value)} className={input} {...aria("description")} />
          {problem("description")}
        </div>
        <div className="grid grid-cols-2 gap-4">
          <div>
            <label htmlFor="price" className="mb-1 block text-sm font-medium">Price (LKR)</label>
            <input id="price" inputMode="decimal" value={form.price} onChange={(e) => set("price", e.target.value)} className={input} {...aria("price")} />
            {problem("price")}
          </div>
          <div>
            <label htmlFor="stockQuantity" className="mb-1 block text-sm font-medium">Stock</label>
            <input id="stockQuantity" inputMode="numeric" value={form.stockQuantity} onChange={(e) => set("stockQuantity", e.target.value)} className={input} {...aria("stockQuantity")} />
            {problem("stockQuantity")}
          </div>
        </div>
        <div>
          <label htmlFor="imageUrl" className="mb-1 block text-sm font-medium">Image address (optional)</label>
          <input id="imageUrl" value={form.imageUrl} onChange={(e) => set("imageUrl", e.target.value)} placeholder="https://…" className={input} {...aria("imageUrl")} />
          {problem("imageUrl")}
        </div>
        <label className="flex items-center gap-2">
          <input type="checkbox" checked={form.active} onChange={(e) => set("active", e.target.checked)} />
          <span>Active (shown in the shop)</span>
        </label>
        <button type="submit" disabled={busy} className="rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50">
          {busy ? "Saving…" : "Save product"}
        </button>
      </form>
    </section>
  );
}

export function AdminProductNewPage() {
  return <ProductFormView initial={emptyForm} />;
}

export function AdminProductEditPage() {
  const { id = "" } = useParams();
  const validId = /^\d+$/.test(id); // anything else cannot be a product: no request is made
  const product = useRemote((signal) => (validId ? fetchAdminProduct(id, signal) : Promise.reject(new ApiError(404, {}))), id);

  if (product.error instanceof ApiError && product.error.status === 404) {
    return (
      <section>
        <h2 className="mb-2 text-lg font-medium">Product not found</h2>
        <Link to="/admin/products" className="underline">Back to products</Link>
      </section>
    );
  }
  if (product.error !== undefined) return <AdminError error={product.error} />;
  if (!product.data) return <p>Loading…</p>;
  return <ProductFormView key={id} id={id} initial={formFromProduct(product.data)} />;
}
