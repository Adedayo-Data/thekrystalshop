import type { OrderState } from "../types/api";
import Icon from "./Icon";

type MilestonesProps = {
  state: OrderState;
  /** Used to place a DISPUTED order on the path. */
  dispatchedAt?: string;
  deliveredAt?: string;
};

const STEPS = ["Paid", "Dispatched", "Delivered", "Released"] as const;

/** How many steps are done for a given state (0 to 4). */
function doneCount(props: MilestonesProps): number {
  switch (props.state) {
    case "PAID":
      return 1;
    case "DISPATCHED":
      return 2;
    case "DELIVERED":
      return 3;
    case "RELEASABLE":
    case "PAID_OUT":
      return 4;
    case "DISPUTED":
      return props.deliveredAt ? 3 : props.dispatchedAt ? 2 : 1;
    case "REFUNDED":
      return 1;
    default:
      return 0;
  }
}

export default function Milestones(props: MilestonesProps) {
  const done = doneCount(props);
  return (
    <ol className="flex items-start justify-between gap-1" aria-label="Order progress">
      {STEPS.map((label, i) => {
        const finished = i < done;
        return (
          <li key={label} className="flex flex-1 flex-col items-center gap-1 text-center">
            <span
              className={`flex size-8 items-center justify-center rounded-full border-2 ${
                finished ? "border-trust bg-trust-wash text-trust" : "border-rule bg-card text-hint"
              }`}
            >
              {finished ? <Icon name="check" size={16} /> : <span className="text-xs font-bold">{i + 1}</span>}
            </span>
            <span className={`text-xs font-semibold ${finished ? "text-trust" : "text-hint"}`}>
              {label}
              <span className="sr-only">{finished ? ", done" : ", not yet"}</span>
            </span>
          </li>
        );
      })}
    </ol>
  );
}
