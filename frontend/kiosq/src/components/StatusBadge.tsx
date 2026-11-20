import type { OrderState } from "../types/api";
import Icon from "./Icon";
import type { IconName } from "./Icon";

type Tone = "green" | "amber" | "neutral";

const BADGES: Record<OrderState, { label: string; tone: Tone; icon: IconName }> = {
  CREATED: { label: "Not paid yet", tone: "amber", icon: "warning" },
  PAID: { label: "Paid, held in escrow", tone: "green", icon: "lock" },
  DISPATCHED: { label: "On the way", tone: "neutral", icon: "chevron" },
  DELIVERED: { label: "Delivered, checking time", tone: "neutral", icon: "shield" },
  RELEASABLE: { label: "Waiting for payout", tone: "green", icon: "check" },
  PAID_OUT: { label: "Paid out", tone: "green", icon: "check" },
  DISPUTED: { label: "Issue reported", tone: "amber", icon: "warning" },
  REFUNDED: { label: "Refunded", tone: "neutral", icon: "check" },
  EXPIRED: { label: "Not paid", tone: "neutral", icon: "close" },
  CANCELLED: { label: "Not paid", tone: "neutral", icon: "close" },
};

const TONES: Record<Tone, string> = {
  green: "border-trust bg-trust-wash text-trust",
  amber: "border-warn bg-warn-wash text-warn",
  neutral: "border-ink bg-card text-ink",
};

export default function StatusBadge({ state }: { state: OrderState }) {
  const badge = BADGES[state];
  return (
    <span
      className={`inline-flex min-h-8 items-center gap-1.5 rounded-full border-2 px-3 py-1 text-sm font-bold ${TONES[badge.tone]}`}
    >
      <Icon name={badge.icon} size={16} />
      {badge.label}
    </span>
  );
}
