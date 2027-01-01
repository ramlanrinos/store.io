import { formatPrice } from "../catalog";
import type { Order, OrderStatus } from "../orders";

const STATUS_STYLE: Record<OrderStatus, string> = {
  PENDING: "bg-amber-100 text-amber-800",
  PENDING_PAYMENT: "bg-amber-100 text-amber-800",
  PAID: "bg-green-100 text-green-800",
  PROCESSING: "bg-blue-100 text-blue-800",
  SHIPPED: "bg-blue-100 text-blue-800",
  DELIVERED: "bg-green-100 text-green-800",
  FAILED: "bg-red-100 text-red-800",
  CANCELLED: "bg-slate-200 text-slate-700",
  REFUNDED: "bg-slate-200 text-slate-700",
};
const STATUS_LABEL: Record<OrderStatus, string> = {
  PENDING: "Pending",
  PENDING_PAYMENT: "Awaiting payment",
  PAID: "Paid",
  PROCESSING: "Processing",
  SHIPPED: "Shipped",
  DELIVERED: "Delivered",
  FAILED: "Failed",
  CANCELLED: "Cancelled",
  REFUNDED: "Refunded",
};

export function StatusBadge({ status }: { status: OrderStatus }) {
  return <span className={`rounded px-2 py-0.5 text-xs ${STATUS_STYLE[status]}`}>{STATUS_LABEL[status]}</span>;
}

// The lines, the delivery address and the total of an order, exactly as Order sent them.
export function OrderBody({ order }: { order: Order }) {
  return (
    <>
      {order.items.length === 0 ? (
        <p className="mb-4 text-slate-600">No items were reserved for this order.</p>
      ) : (
        <ul className="mb-4 divide-y divide-slate-200 rounded border border-slate-200 bg-white">
          {order.items.map((item) => (
            <li key={item.productId} className="flex flex-wrap items-center justify-between gap-3 p-3">
              <span className="min-w-48 flex-1 font-medium">{item.name}</span>
              <span className="text-sm text-slate-500">{formatPrice(item.unitPrice)} × {item.quantity}</span>
              <span className="w-28 text-right font-semibold">{formatPrice(item.lineTotal)}</span>
            </li>
          ))}
        </ul>
      )}
      <p className="mb-4 text-right text-lg">
        Total: <strong data-testid="order-total">{formatPrice(order.total)}</strong>
      </p>
      <div className="rounded border border-slate-200 bg-white p-3 text-sm">
        <h3 className="mb-1 font-medium">Delivery address</h3>
        <p>{order.shipping.name}</p>
        <p>{order.shipping.line1}</p>
        {order.shipping.line2 && <p>{order.shipping.line2}</p>}
        <p>{order.shipping.city}</p>
        <p>{order.shipping.phone}</p>
      </div>
    </>
  );
}
