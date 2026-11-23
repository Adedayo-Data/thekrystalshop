import { useState } from "react";
import { Link } from "react-router";
import { ApiError } from "../api/client";
import { payOrder } from "../api/orders";
import { messageFor } from "../lib/errors";
import type { OrderView } from "../types/api";
import Button from "./Button";
import Card from "./Card";
import Icon from "./Icon";

type UnpaidOrderCardProps = {
  orderId: string;
  view: OrderView;
  /** Current time in ms, kept fresh by the page. */
  now: number;
  /** Asks the server to check the payment again. */
  onCheck: () => void;
};

/**
 * Shown while an order is CREATED. A buyer who comes back to their order link without having paid (for example
 * after the phone ran out of memory at checkout) sees what they ordered and can go straight back to the same
 * Flutterwave checkout. If the server could not tell whether they paid, "Check again" comes first so nobody is
 * pushed to pay twice.
 */
export default function UnpaidOrderCard({ orderId, view, now, onCheck }: UnpaidOrderCardProps) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const expiresMs = view.expiresAt ? new Date(view.expiresAt).getTime() : null;
  const expired = expiresMs !== null && !Number.isNaN(expiresMs) && now >= expiresMs;
  const minutesLeft =
    expiresMs !== null && !Number.isNaN(expiresMs) ? Math.max(1, Math.ceil((expiresMs - now) / 60_000)) : null;
  const unknown = view.paymentCheck === "UNKNOWN";

  async function continueToPayment() {
    setBusy(true);
    setError(null);
    try {
      const { checkoutLink } = await payOrder(orderId);
      window.location.assign(checkoutLink);
    } catch (err) {
      const api = err instanceof ApiError ? err : new ApiError(500, "INTERNAL_ERROR", "");
      if (api.code === "ORDER_EXPIRED") {
        onCheck();
        return;
      }
      setError(messageFor(api));
      setBusy(false);
    }
  }

  if (expired) {
    return (
      <Card className="flex flex-col gap-3">
        <p className="flex items-center gap-2 text-base font-bold">
          <Icon name="warning" />
          This order was not paid in time
        </p>
        <p className="text-sm text-ink-soft">
          Orders stay open for 30 minutes. If you already paid, tap Check again. Otherwise start again from the
          product.
        </p>
        {view.productId ? (
          <Link
            to={`/p/${encodeURIComponent(view.productId)}`}
            className="inline-flex min-h-12 items-center justify-center rounded-full border-2 border-ink bg-ink px-6 py-2 text-base font-bold text-white"
          >
            Start again
          </Link>
        ) : null}
        <Button variant="secondary" onClick={onCheck}>
          Check again
        </Button>
      </Card>
    );
  }

  return (
    <Card className="flex flex-col gap-3">
      <p className="flex items-center gap-2 text-base font-bold">
        <Icon name={unknown ? "warning" : "lock"} />
        {unknown ? "We could not confirm your payment yet" : "You have not paid yet"}
      </p>
      <p className="text-sm text-ink-soft">
        {unknown
          ? "If you already paid, wait a minute and tap Check again. Only pay again if you are sure the first payment did not go through."
          : "Your order is saved. Continue to payment to finish it. Your money is held safely until your order arrives."}
      </p>
      {minutesLeft !== null ? (
        <p className="text-sm font-semibold text-ink">
          Pay within {minutesLeft} {minutesLeft === 1 ? "minute" : "minutes"} to keep this order.
        </p>
      ) : null}
      {error ? (
        <p role="alert" className="text-sm font-semibold text-danger">
          {error}
        </p>
      ) : null}
      {unknown ? (
        <>
          <Button onClick={onCheck}>Check again</Button>
          <Button variant="secondary" loading={busy} onClick={continueToPayment}>
            I have not paid. Continue to payment
          </Button>
        </>
      ) : (
        <>
          <Button loading={busy} onClick={continueToPayment}>
            Continue to payment
          </Button>
          <Button variant="secondary" onClick={onCheck}>
            I already paid. Check again
          </Button>
        </>
      )}
    </Card>
  );
}
