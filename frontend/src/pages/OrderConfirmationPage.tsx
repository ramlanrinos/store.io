import { Link, useParams } from "react-router";
import { ApiError } from "../api";
import { describeOrderError, fetchOrder, formatDate } from "../orders";
import { useRemote } from "../useRemote";
import { OrderBody, StatusBadge } from "./OrderParts";

export default function OrderConfirmationPage() {
  const { id = "" } = useParams();
  const validId = /^\d+$/.test(id);
  const order = useRemote((signal) => (validId ? fetchOrder(id, signal) : Promise.reject(new ApiError(404, {}))), id);

  if (order.error !== undefined) {
    return (
      <section>
        <p role="alert" className="mb-3 text-red-700">{describeOrderError(order.error)}</p>
        <Link to="/orders" className="underline">My orders</Link>
      </section>
    );
  }
  if (!order.data) return <p>Loading…</p>;

  const o = order.data;
  return (
    <section>
      {o.status === "PENDING_PAYMENT" ? (
        <>
          <h2 className="mb-1 text-xl font-semibold">Your order is placed.</h2>
          <p className="mb-4 text-slate-600">Order #{o.id} · {formatDate(o.createdAt)} · awaiting payment</p>
          <p className="mb-4"><Link to={`/orders/${o.id}/pay`} className="underline">Pay now</Link></p>
        </>
      ) : o.status === "PAID" ? (
        <>
          <h2 className="mb-1 text-xl font-semibold">Thank you! Your order is paid.</h2>
          <p className="mb-4 text-slate-600">Order #{o.id} · {formatDate(o.createdAt)}</p>
        </>
      ) : (
        <>
          <h2 className="mb-1 text-xl font-semibold">Order #{o.id}</h2>
          <p className="mb-4 flex items-center gap-2 text-slate-600">{formatDate(o.createdAt)} <StatusBadge status={o.status} /></p>
        </>
      )}
      <OrderBody order={o} />
      <p className="mt-6 flex gap-4">
        <Link to={`/orders/${o.id}`} className="underline">View order</Link>
        <Link to="/orders" className="underline">My orders</Link>
        <Link to="/" className="underline">Continue shopping</Link>
      </p>
    </section>
  );
}
