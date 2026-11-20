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
      <p className="text-sm text-ink-soft">
        Give this PIN to the delivery person only when you have your item.
      </p>
    </Card>
  );
}
