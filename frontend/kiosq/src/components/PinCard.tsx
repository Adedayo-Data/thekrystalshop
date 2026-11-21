import type { OrderState } from "../types/api";
import Card from "./Card";
import Icon from "./Icon";

type PinCardProps = {
  state: OrderState;
  pin?: string;
};

/** Shows the delivery PIN only in PAID or DISPATCHED, and only when the API sent one. */
export default function PinCard({ state, pin }: PinCardProps) {
  if ((state !== "PAID" && state !== "DISPATCHED") || !pin) return null;
  return (
    <Card className="flex flex-col items-center gap-2 text-center">
      <div className="flex items-center gap-2">
        <Icon name="lock" />
        <h3 className="text-base font-bold">Your delivery PIN</h3>
      </div>
      <p aria-label={`PIN ${pin.split("").join(" ")}`} className="text-4xl font-extrabold tracking-[0.3em]">
        {pin}
      </p>
      <p
        role="note"
        className="rounded-card border-2 border-warn bg-warn-wash p-3 text-left text-sm font-bold text-ink"
      >
        Save this 4-digit PIN now. You must give it to the delivery person when your item arrives to mark
        your order as delivered.
      </p>
    </Card>
  );
}
