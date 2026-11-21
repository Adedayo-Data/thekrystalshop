import { useState } from "react";
import { Link } from "react-router";
import { listOrders } from "../api/seller";
import EmptyState from "../components/EmptyState";
import ErrorState from "../components/ErrorState";
import LoadingState from "../components/LoadingState";
import StatusBadge from "../components/StatusBadge";
import { deliveryUrl } from "../lib/cloudinary";
import { formatNaira } from "../lib/money";
import { usePolledAsync } from "../lib/usePolledAsync";
import type { OrderState, SellerOrderSummary } from "../types/api";

type Filter = { key: string; label: string; states: OrderState[] | null };

const FILTERS: Filter[] = [
  { key: "all", label: "All", states: null },
  { key: "pin", label: "Waiting for PIN", states: ["DISPATCHED"] },
  { key: "paid", label: "Paid", states: ["PAID"] },
  { key: "delivered", label: "Delivered", states: ["DELIVERED"] },
  { key: "payout", label: "Waiting for payout", states: ["RELEASABLE"] },
  { key: "paidout", label: "Paid out", states: ["PAID_OUT"] },
  { key: "issues", label: "Issues", states: ["DISPUTED"] },
];

function formatDate(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleDateString("en-NG", { day: "numeric", month: "short", year: "numeric" });
}

function Thumb({ url }: { url?: string }) {
  if (!url) {
    return (
      <div
        aria-hidden="true"
        className="size-16 shrink-0 rounded-lg border-2 border-ink bg-rule"
      />
    );
  }
  return (
    <img
      src={deliveryUrl(url, 64)}
      alt=""
      width={64}
      height={64}
      loading="lazy"
      decoding="async"
      className="size-16 shrink-0 rounded-lg border-2 border-ink object-cover"
    />
  );
}

function OrderRow({ order }: { order: SellerOrderSummary }) {
  return (
    <li>
      <Link
        to={`/app/orders/${encodeURIComponent(order.orderId)}`}
        className="flex min-h-16 items-center gap-3 rounded-card border-2 border-ink bg-card p-3"
      >
        <Thumb url={order.productImageUrl} />
        <div className="flex min-w-0 flex-1 flex-col items-start gap-1">
          <p className="w-full truncate text-base font-bold text-ink">{order.productName}</p>
          <StatusBadge state={order.state} />
          <p className="text-sm text-ink-soft">
            {formatNaira(order.totalKobo)} · {formatDate(order.createdAt)}
          </p>
        </div>
      </Link>
    </li>
  );
}

export default function SellerOrdersPage() {
  const { state, reload } = usePolledAsync(() => listOrders());
  const [filterKey, setFilterKey] = useState("all");

  return (
    <div className="flex flex-col gap-4 p-4">
      <h1 className="text-2xl font-extrabold text-ink">Orders</h1>
      {state.status === "loading" ? <LoadingState message="Loading your orders" /> : null}
      {state.status === "error" ? <ErrorState error={state.error} onRetry={reload} /> : null}
      {state.status === "ready" ? (
        (() => {
          const filter = FILTERS.find((f) => f.key === filterKey) ?? FILTERS[0];
          const orders = filter.states
            ? state.data.filter((o) => filter.states!.includes(o.state))
            : state.data;
          return (
            <>
              <div role="group" aria-label="Filter orders" className="-mx-4 flex gap-2 overflow-x-auto px-4 pb-1">
                {FILTERS.map((f) => {
                  const active = f.key === filterKey;
                  return (
                    <button
                      key={f.key}
                      type="button"
                      aria-pressed={active}
                      onClick={() => setFilterKey(f.key)}
                      className={`min-h-11 shrink-0 rounded-full border-2 px-4 text-sm font-bold ${
                        active
                          ? "border-trust bg-trust-wash text-trust"
                          : "border-ink bg-card text-ink"
                      }`}
                    >
                      {f.label}
                    </button>
                  );
                })}
              </div>
              {state.data.length === 0 ? (
                <EmptyState
                  title="No orders yet"
                  text="When a buyer pays for one of your products, the order shows up here."
                />
              ) : orders.length === 0 ? (
                <EmptyState title="Nothing here" text="No orders match this filter." />
              ) : (
                <ul className="flex flex-col gap-3">
                  {orders.map((o) => (
                    <OrderRow key={o.orderId} order={o} />
                  ))}
                </ul>
              )}
            </>
          );
        })()
      ) : null}
    </div>
  );
}
