import type { ApiError } from "../api/client";
import { messageFor } from "../lib/errors";
import Button from "./Button";
import Icon from "./Icon";

type ErrorStateProps = {
  error: ApiError;
  onRetry?: () => void;
  /** Passed to messageFor, for example "login". */
  context?: string;
};

export default function ErrorState({ error, onRetry, context }: ErrorStateProps) {
  return (
    <div
      role="alert"
      className="flex flex-col items-center gap-3 rounded-card border-2 border-danger bg-danger-wash px-4 py-6 text-center"
    >
      <Icon name="warning" size={28} className="text-danger" />
      <p className="text-base font-semibold text-ink">{messageFor(error, context)}</p>
      {onRetry ? (
        <Button variant="secondary" onClick={onRetry}>
          Try again
        </Button>
      ) : null}
    </div>
  );
}
