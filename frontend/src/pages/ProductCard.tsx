import { Link } from "react-router";
import { formatPrice, type Product } from "../catalog";

// The product picture, or a plain placeholder when there is none (the demo catalog has no images).
export function ProductImage({ product, className }: { product: Product; className: string }) {
  if (product.imageUrl) {
    return <img src={product.imageUrl} alt={product.name} loading="lazy" className={`${className} object-cover`} />;
  }
  return (
    <div role="img" aria-label="No image available" className={`${className} flex items-center justify-center bg-slate-200 text-sm text-slate-500`}>
      No image
    </div>
  );
}

export const stockLabel = (product: Product) => (product.stockQuantity > 0 ? "In stock" : "Out of stock");

export default function ProductCard({ product }: { product: Product }) {
  return (
    <li className="overflow-hidden rounded border border-slate-200 bg-white">
      <Link to={`/products/${product.id}`} className="block hover:bg-slate-50">
        <ProductImage product={product} className="h-36 w-full" />
        <div className="p-3">
          <h3 className="font-medium">{product.name}</h3>
          <p className="text-sm text-slate-500">{product.categoryName}</p>
          <p className="mt-2 font-semibold">{formatPrice(product.price)}</p>
          <p className={`text-sm ${product.stockQuantity > 0 ? "text-green-700" : "text-slate-500"}`}>{stockLabel(product)}</p>
        </div>
      </Link>
    </li>
  );
}
