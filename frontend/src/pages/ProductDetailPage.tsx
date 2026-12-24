import { Link, useParams } from "react-router";
import { ApiError, describeError } from "../api";
import { fetchProduct, formatPrice } from "../catalog";
import { useRemote } from "../useRemote";
import AddToCart from "./AddToCart";
import { ProductImage, stockLabel } from "./ProductCard";

function NotFound() {
  return (
    <section>
      <h2 className="mb-2 text-lg font-medium">Product not found</h2>
      <p className="mb-4">This product does not exist or is no longer available.</p>
      <Link to="/" className="underline">Back to products</Link>
    </section>
  );
}

export default function ProductDetailPage() {
  const { id = "" } = useParams();
  const validId = /^\d+$/.test(id); // anything else cannot be a product: no request is made
  const product = useRemote((signal) => (validId ? fetchProduct(id, signal) : Promise.reject(new ApiError(404, {}))), id);

  if (product.error instanceof ApiError && product.error.status === 404) return <NotFound />;
  if (product.error !== undefined) return <p role="alert" className="text-red-700">{describeError(product.error)}</p>;
  if (!product.data) return <p>Loading…</p>;

  const p = product.data;
  return (
    <article>
      <Link to="/" className="mb-4 inline-block text-sm underline">← Back to products</Link>
      <div className="grid gap-6 md:grid-cols-2">
        <ProductImage product={p} className="h-64 w-full rounded md:h-80" />
        <div>
          <h2 className="text-2xl font-semibold">{p.name}</h2>
          <p className="mb-3 text-slate-500">{p.categoryName}</p>
          <p className="mb-1 text-xl font-semibold">{formatPrice(p.price)}</p>
          <p className={`mb-4 text-sm ${p.stockQuantity > 0 ? "text-green-700" : "text-slate-500"}`}>{stockLabel(p)}</p>
          <div className="mb-4"><AddToCart product={p} /></div>
          <p className="whitespace-pre-line">{p.description}</p>
        </div>
      </div>
    </article>
  );
}
