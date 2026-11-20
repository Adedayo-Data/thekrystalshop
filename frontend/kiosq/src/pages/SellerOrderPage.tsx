import { useState } from "react";
import type { FormEvent } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api/client";
import { deliverOrder, dispatchOrder, getOrder } from "../api/seller";
import Button from "../components/Button";
import Card from "../components/Card";
import ErrorState from "../components/ErrorState";
import Icon from "../components/Icon";
import LoadingState from "../components/LoadingState";
import PhotoPicker from "../components/PhotoPicker";
import StatusBadge from "../components/StatusBadge";
import { messageFor } from "../lib/errors";
import { formatNaira } from "../lib/money";
import { useAsync } from "../lib/useAsync";
import { useImageUploads } from "../lib/useImageUploads";
import type { DeliveryMethod, SellerOrderDetail } from "../types/api";

const METHODS: { value: DeliveryMethod; label: string }[] = [
  { value: "SELLER", label: "I am delivering" },
  { value: "TRUSTED_PERSON", label: "Someone I trust" },
  { value: "COURIER", label: "Courier" },
];

function formatDateTime(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleString("en-NG", {
    day: "numeric",
    month: "short",
    hour: "numeric",
    minute: "2-digit",
  });
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-sm text-hint">{label}</dt>
      <dd className="text-base font-bold text-ink break-words">{value}</dd>
    </div>
  );
}

function DispatchForm({ order, onDone }: { order: SellerOrderDetail; onDone: () => void }) {
  const [method, setMethod] = useState<DeliveryMethod>("SELLER");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const uploads = useImageUploads();
  const busy = saving || uploads.busy;

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setError(null);
    setSaving(true);
    try {
      let packedPhotoUrl: string | null = null;
      if (uploads.items.length > 0) {
        const urls = await uploads.upload();
        if (!urls) {
          setError("The photo did not upload. Retry it or remove it.");
          return;
        }
        packedPhotoUrl = urls[0];
      }
      await dispatchOrder(order.orderId, { deliveryMethod: method, packedPhotoUrl });
      onDone();
    } catch (err) {
      if (err instanceof ApiError) setError(messageFor(err));
      else setError("Something went wrong. Try again.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <Card>
      <form onSubmit={onSubmit} className="flex flex-col gap-4">
        <h2 className="text-lg font-extrabold text-ink">Send this order</h2>
        <fieldset className="flex flex-col gap-2">
          <legend className="mb-1 text-sm font-bold text-ink">Who is delivering?</legend>
          {METHODS.map((m) => (
            <label
              key={m.value}
              className={`flex min-h-12 cursor-pointer items-center gap-3 rounded-input border-2 px-3 ${
                method === m.value ? "border-ink bg-trust-wash" : "border-ink bg-card"
              }`}
            >
              <input
                type="radio"
                name="deliveryMethod"
                value={m.value}
                checked={method === m.value}
                onChange={() => setMethod(m.value)}
                className="size-5 accent-black"
              />
              <span className="font-bold text-ink">{m.label}</span>
            </label>
          ))}
        </fieldset>
        <div className="flex flex-col gap-2">
          <p className="text-sm font-bold text-ink">Photo of the packed item (optional)</p>
          <PhotoPicker uploads={uploads} />
        </div>
        {error ? (
          <p role="alert" className="text-sm font-bold text-danger">
            {error}
          </p>
        ) : null}
        <Button type="submit" loading={busy}>
          Mark as sent
        </Button>
      </form>
    </Card>
  );
}

function PinForm({ order, onDone }: { order: SellerOrderDetail; onDone: (deadline: string) => void }) {
  const [pin, setPin] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [locked, setLocked] = useState(order.pinLocked);
  const [limited, setLimited] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (saving || locked || !/^\d{4}$/.test(pin)) return;
    setError(null);
    setLimited(false);
    setSaving(true);
    try {
      const res = await deliverOrder(order.orderId, { pin });
      onDone(res.inspectionDeadline);
    } catch (err) {
      setPin("");
      if (err instanceof ApiError) {
        if (err.code === "ORDER_LOCKED") setLocked(true);
        else if (err.status === 429 || err.code === "RATE_LIMITED") setLimited(true);
        else setError(messageFor(err));
      } else {
        setError("Something went wrong. Try again.");
      }
    } finally {
      setSaving(false);
    }
  }

  return (
    <Card>
      <form onSubmit={onSubmit} className="flex flex-col gap-4">
        <h2 className="text-lg font-extrabold text-ink">Confirm delivery</h2>
        <p className="text-base text-ink">
          The buyer gives the 4-digit PIN to the delivery person when they have their item. The
          delivery person gives it to you. Type it here.
        </p>
        {locked ? (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-input border-2 border-danger bg-danger-wash p-3 text-sm font-bold text-ink"
          >
            <Icon name="warning" size={20} className="text-danger" />
            <span>
              This order is locked after 5 wrong tries. Kiosq support must unlock it before you can
              try again.
            </span>
          </div>
        ) : null}
        <div className="flex flex-col gap-1">
          <label htmlFor="delivery-pin" className="text-sm font-bold text-ink">
            Delivery PIN
          </label>
          <input
            id="delivery-pin"
            type="text"
            inputMode="numeric"
            autoComplete="off"
            maxLength={4}
            pattern="[0-9]{4}"
            value={pin}
            disabled={locked || saving}
            onChange={(e) => setPin(e.target.value.replace(/\D/g, "").slice(0, 4))}
            aria-invalid={error ? true : undefined}
            className="h-14 w-full rounded-input border-2 border-ink bg-card px-3 text-center text-2xl font-extrabold tracking-[0.5em] text-ink disabled:opacity-50"
          />
        </div>
        {error ? (
          <p role="alert" className="text-sm font-bold text-danger">
            {error}
          </p>
        ) : null}
        {limited ? (
          <p role="alert" className="text-sm font-bold text-danger">
            Too many tries, wait a minute
          </p>
        ) : null}
        <Button type="submit" loading={saving} disabled={locked || pin.length !== 4}>
          Confirm delivery
        </Button>
      </form>
    </Card>
  );
}

export default function SellerOrderPage() {
  const { id = "" } = useParams();
  const { state, reload } = useAsync(() => getOrder(id), [id]);
  const [deadline, setDeadline] = useState<string | null>(null);

  return (
    <div className="flex flex-col gap-4 p-4">
      <Link to="/app" className="inline-flex min-h-11 items-center gap-1 text-sm font-bold text-ink underline">
        Back to orders
      </Link>
      {state.status === "loading" ? <LoadingState message="Loading order" /> : null}
      {state.status === "error" ? <ErrorState error={state.error} onRetry={reload} /> : null}
      {state.status === "ready" ? (
        <OrderBody
          order={state.data}
          deadline={deadline}
          onDispatched={reload}
          onDelivered={(d) => {
            setDeadline(d);
            reload();
          }}
        />
      ) : null}
    </div>
  );
}

function OrderBody({
  order,
  deadline,
  onDispatched,
  onDelivered,
}: {
  order: SellerOrderDetail;
  deadline: string | null;
  onDispatched: () => void;
  onDelivered: (deadline: string) => void;
}) {
  const shownDeadline = order.inspectionDeadline ?? deadline;
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-xl font-extrabold text-ink">{order.productName}</h1>
        <StatusBadge state={order.state} />
      </div>
      <Card>
        <dl className="flex flex-col gap-3">
          <Row label="Buyer" value={order.buyerName} />
          <Row label="Phone" value={order.buyerPhone} />
          <Row label="Delivery address" value={order.deliveryAddress} />
          <Row label="Order total" value={formatNaira(order.totalKobo)} />
          <Row label="You receive" value={formatNaira(order.payoutKobo)} />
        </dl>
      </Card>
      {order.state === "PAID" ? <DispatchForm order={order} onDone={onDispatched} /> : null}
      {order.state === "DISPATCHED" ? <PinForm order={order} onDone={onDelivered} /> : null}
      {shownDeadline && order.state !== "PAID" && order.state !== "DISPATCHED" ? (
        <Card className="flex items-start gap-2">
          <Icon name="shield" size={20} className="text-trust" />
          <p className="text-base text-ink">
            Delivery confirmed. The buyer can report an issue until{" "}
            <span className="font-bold">{formatDateTime(shownDeadline)}</span>.
          </p>
        </Card>
      ) : null}
      {order.state === "RELEASABLE" ? (
        <p className="text-base text-ink">Waiting for payout.</p>
      ) : null}
    </>
  );
}
