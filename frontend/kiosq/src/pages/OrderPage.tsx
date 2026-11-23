import { useEffect, useState } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api/client";
import { confirmDelivery, getOrder } from "../api/orders";
import Button from "../components/Button";
import Card from "../components/Card";
import ErrorState from "../components/ErrorState";
import Icon from "../components/Icon";
import LoadingState from "../components/LoadingState";
import Logo from "../components/Logo";
import Milestones from "../components/Milestones";
import MoneyLines from "../components/MoneyLines";
import PinCard from "../components/PinCard";
import ProductImage from "../components/ProductImage";
import ReceiptLinkCard from "../components/ReceiptLinkCard";
import RecoverAccess from "../components/RecoverAccess";
import ReportIssueSheet from "../components/ReportIssueSheet";
import StatusBadge from "../components/StatusBadge";
import { SUPPORT_EMAIL } from "../lib/config";
import { messageFor } from "../lib/errors";
import { readTokenFromLocation } from "../lib/orderToken";
import { tokenStore } from "../lib/tokenStore";
import { useAsync } from "../lib/useAsync";
import { useNoIndex } from "../lib/useNoIndex";
import type { OrderState, OrderView } from "../types/api";

const FINAL_STATES: OrderState[] = ["PAID_OUT", "REFUNDED", "EXPIRED", "CANCELLED"];

const STATE_SENTENCES: Partial<Record<OrderState, string>> = {
  DISPUTED:
    "You reported an issue. Payout is paused while Kiosq looks at it. We will resolve it as a refund or a release.",
  PAID_OUT: "This deal is complete. The seller has been paid.",
  REFUNDED: "Your money was refunded to you.",
  EXPIRED: "This order was not paid in time. Start again from the product link.",
  CANCELLED: "This order was cancelled and no payment was taken.",
};

function formatDeadline(iso: string): string {
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? iso
    : date.toLocaleString("en-NG", { dateStyle: "medium", timeStyle: "short" });
}

export default function OrderPage() {
  const { orderId = "" } = useParams();
  useNoIndex();

  // Start-up: save the token, strip it from the address bar, then allow the first request.
  const [ready, setReady] = useState(false);
  const [hasToken, setHasToken] = useState(false);
  useEffect(() => {
    const found = readTokenFromLocation(window.location.hash, window.location.search);
    if (found) {
      tokenStore.setOrder(orderId, found);
      window.history.replaceState(null, "", `/orders/${encodeURIComponent(orderId)}`);
    }
    // One-time start-up from an external system (URL and storage), so setState here is intended.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setHasToken(tokenStore.getOrder(orderId) !== null);
    setReady(true);
  }, [orderId]);

  const [lastState, setLastState] = useState<OrderState | undefined>();
  const { state: loaded, reload } = useAsync<OrderView | null>(async () => {
    if (!ready || !hasToken) return new Promise<OrderView | null>(() => undefined);
    const order = await getOrder(orderId);
    return order;
  }, [orderId, ready, hasToken]);

  const [confirming, setConfirming] = useState(false);
  const [confirmError, setConfirmError] = useState<ApiError | null>(null);
  const [reportOpen, setReportOpen] = useState(false);

  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 30_000);
    return () => window.clearInterval(id);
  }, []);

  const order = loaded.status === "ready" ? loaded.data : null;
  const orderState = order?.state;

  if (orderState && orderState !== lastState) setLastState(orderState);
  useEffect(() => {
    if (!orderState) return;
    if (FINAL_STATES.includes(orderState)) tokenStore.clearOrder(orderId);
  }, [orderState, orderId]);

  const header = (
    <header className="flex justify-center py-3">
      <Logo size="md" />
    </header>
  );
  const shell = (content: React.ReactNode) => (
    <main className="mx-auto flex min-h-dvh w-full max-w-[480px] flex-col gap-4 bg-paper px-4 pb-10 md:max-w-xl md:py-6">
      {header}
      {content}
    </main>
  );

  const recovered = () => {
    setHasToken(true);
    reload();
  };

  if (!ready) return shell(<LoadingState message="Checking your payment" />);
  if (!hasToken) {
    return shell(<RecoverAccess orderId={orderId} onRecovered={recovered} state={lastState} />);
  }
  if (loaded.status === "loading") return shell(<LoadingState message="Checking your payment" />);

  if (loaded.status === "error") {
    const err = loaded.error;
    if (err.status === 401 || err.status === 403) {
      return shell(
        <RecoverAccess orderId={orderId} onRecovered={recovered} tokenRejected state={lastState} />,
      );
    }
    if (err.code === "PAYMENT_NOT_CONFIRMED") {
      return shell(<NotConfirmed onCheck={reload} />);
    }
    return shell(<ErrorState error={err} onRetry={reload} />);
  }

  const view = loaded.data;
  const state = view?.state;
  if (!view || !state) return shell(<ErrorState error={new ApiError(500, "INTERNAL_ERROR", "")} onRetry={reload} />);

  const windowOpen = view.inspectionDeadline
    ? now < new Date(view.inspectionDeadline).getTime()
    : false;

  async function handleConfirm() {
    setConfirming(true);
    setConfirmError(null);
    try {
      await confirmDelivery(orderId);
      reload();
    } catch (err) {
      setConfirmError(err instanceof ApiError ? err : new ApiError(500, "INTERNAL_ERROR", ""));
    } finally {
      setConfirming(false);
    }
  }

  return shell(
    <>
      <Card className="flex flex-col gap-3">
        {view.productImageUrl ? (
          <ProductImage url={view.productImageUrl} alt={view.productName ?? "Product"} width={160} priority className="w-32 self-center" />
        ) : null}
        <div className="flex flex-col gap-1">
          {view.productName ? <h1 className="text-xl font-bold">{view.productName}</h1> : null}
          {view.sellerStoreName ? <p className="text-sm text-ink-soft">{view.sellerStoreName}</p> : null}
        </div>
        <div>
          <StatusBadge state={state} />
        </div>
        {state !== "CREATED" && state !== "EXPIRED" && state !== "CANCELLED" ? (
          <Milestones state={state} dispatchedAt={view.dispatchedAt} deliveredAt={view.deliveredAt} />
        ) : null}
      </Card>

      {state === "CREATED" ? <NotConfirmed onCheck={reload} /> : null}

      <PinCard state={state} pin={view.deliveryPin} />

      <Card>
        <MoneyLines
          itemPriceKobo={view.itemPriceKobo}
          buyerFeeKobo={view.buyerFeeKobo}
          totalKobo={view.totalKobo}
        />
      </Card>

      {state === "DELIVERED" ? (
        <Card className="flex flex-col gap-3">
          {view.inspectionDeadline ? (
            <p className="text-sm text-ink-soft">
              You can report an issue until{" "}
              <span className="font-bold text-ink">{formatDeadline(view.inspectionDeadline)}</span>.
            </p>
          ) : null}
          <p className="text-sm text-ink-soft">
            Happy with your item? Tap confirm. Something wrong? Report it before the deadline.
          </p>
          {confirmError ? <ErrorState error={confirmError} onRetry={reload} /> : null}
          <Button onClick={handleConfirm} loading={confirming}>
            <Icon name="check" />
            Confirm delivery and release funds
          </Button>
          {windowOpen ? (
            <Button variant="danger" onClick={() => setReportOpen(true)}>
              <Icon name="warning" />
              Report an issue
            </Button>
          ) : (
            <p className="text-sm font-semibold text-ink">{messageFor(new ApiError(409, "INSPECTION_WINDOW_CLOSED", ""))}</p>
          )}
        </Card>
      ) : null}

      {state === "RELEASABLE" ? (
        <Card className="flex flex-col gap-1">
          <p className="text-base font-bold">Waiting for payout</p>
          <p className="text-sm text-ink-soft">Your inspection window has ended. The seller is being paid.</p>
        </Card>
      ) : null}

      {STATE_SENTENCES[state] ? (
        <Card>
          <p className="text-base">{STATE_SENTENCES[state]}</p>
        </Card>
      ) : null}

      {state === "PAID" || state === "DISPATCHED" ? <ReceiptLinkCard orderId={orderId} strong /> : null}
      {state === "DELIVERED" || state === "DISPUTED" || state === "RELEASABLE" ? (
        <ReceiptLinkCard orderId={orderId} />
      ) : null}

      <Card className="flex flex-col gap-1">
        <p className="text-base font-bold">Need help with this order?</p>
        <p className="text-sm text-ink-soft">
          Write to{" "}
          <a className="font-bold text-ink underline" href={`mailto:${SUPPORT_EMAIL}?subject=Order%20${encodeURIComponent(orderId)}`}>
            {SUPPORT_EMAIL}
          </a>{" "}
          and include this order number: <span className="break-all font-bold text-ink">{orderId}</span>
        </p>
        <Link
          to={`/contact?order=${encodeURIComponent(orderId)}`}
          className="mt-1 text-sm font-bold text-ink underline"
        >
          Or send us a message here
        </Link>
      </Card>

      <ReportIssueSheet
        orderId={orderId}
        open={reportOpen}
        onClose={() => setReportOpen(false)}
        onReported={() => {
          setReportOpen(false);
          reload();
        }}
        onWindowClosed={() => {
          setReportOpen(false);
          reload();
        }}
      />
    </>,
  );
}

function NotConfirmed({ onCheck }: { onCheck: () => void }) {
  return (
    <Card className="flex flex-col gap-3">
      <p className="text-base font-bold">We have not confirmed your payment yet.</p>
      <p className="text-sm text-ink-soft">If you just paid, wait a moment and check again.</p>
      <Button variant="secondary" onClick={onCheck}>
        Check again
      </Button>
    </Card>
  );
}
