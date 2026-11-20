import { useState } from "react";
import { ApiError } from "../api/client";
import { getReturnRules, reportIssue } from "../api/orders";
import { messageFor } from "../lib/errors";
import { useAsync } from "../lib/useAsync";
import { useImageUploads } from "../lib/useImageUploads";
import type { DisputeReason } from "../types/api";
import Button from "./Button";
import ErrorState from "./ErrorState";
import Field from "./Field";
import Icon from "./Icon";
import LoadingState from "./LoadingState";
import PhotoPicker from "./PhotoPicker";
import Sheet from "./Sheet";

type ReportIssueSheetProps = {
  orderId: string;
  open: boolean;
  onClose: () => void;
  onReported: () => void;
  onWindowClosed: () => void;
};

const REASONS: { value: DisputeReason; label: string }[] = [
  { value: "NOT_DELIVERED_OR_DELAYED", label: "Not delivered or delayed" },
  { value: "NOT_AS_DESCRIBED", label: "Not as described" },
  { value: "DAMAGED", label: "Damaged" },
  { value: "OTHER", label: "Something else" },
];

const MAX_NOTE = 1000;
const MAX_PHOTOS = 5;

type FormProps = Omit<ReportIssueSheetProps, "open">;

function ReportForm({ orderId, onClose, onReported, onWindowClosed }: FormProps) {
  const rules = useAsync(() => getReturnRules(orderId), [orderId]);
  const uploads = useImageUploads();
  const [accepted, setAccepted] = useState(false);
  const [reason, setReason] = useState<DisputeReason | null>(null);
  const [note, setNote] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [windowClosed, setWindowClosed] = useState(false);

  const photosNeeded = reason !== null && reason !== "NOT_DELIVERED_OR_DELAYED";
  const missingPhotos = photosNeeded && uploads.items.length === 0;

  async function submit() {
    if (!reason || submitting) return;
    if (missingPhotos) {
      setError(messageFor(new ApiError(400, "PHOTOS_REQUIRED", "")));
      return;
    }
    setError(null);
    setSubmitting(true);
    try {
      let photoUrls: string[] = [];
      if (uploads.items.length > 0) {
        const urls = await uploads.upload();
        if (!urls) {
          setError("Some photos did not upload. Retry them or remove them.");
          return;
        }
        photoUrls = urls;
      }
      const trimmed = note.trim();
      await reportIssue(orderId, {
        reason,
        note: trimmed === "" ? null : trimmed,
        photoUrls,
      });
      onReported();
    } catch (err) {
      if (err instanceof ApiError && err.code === "INSPECTION_WINDOW_CLOSED") {
        setWindowClosed(true);
        onWindowClosed();
      } else if (err instanceof ApiError) {
        setError(messageFor(err));
      } else {
        setError(messageFor(new ApiError(500, "INTERNAL_ERROR", "")));
      }
    } finally {
      setSubmitting(false);
    }
  }

  if (windowClosed) {
    return (
      <div className="flex flex-col gap-4">
        <p role="alert" className="text-base font-semibold text-ink">
          {messageFor(new ApiError(409, "INSPECTION_WINDOW_CLOSED", ""))} You
          can no longer report an issue on this order.
        </p>
        <Button variant="secondary" onClick={onClose}>
          Close
        </Button>
      </div>
    );
  }

  if (rules.state.status === "loading") {
    return <LoadingState message="Loading" />;
  }
  if (rules.state.status === "error") {
    return <ErrorState error={rules.state.error} onRetry={rules.reload} />;
  }

  if (!accepted) {
    return (
      <div className="flex flex-col gap-4">
        <p className="text-base font-bold text-ink">
          Before you report an issue, please read this:
        </p>
        <ul className="list-disc pl-5 text-base text-ink">
          <li>You pay the return transport.</li>
          <li>The item must come back unbroken and in its original condition.</li>
          {rules.state.data.rules.map((rule) => (
            <li key={rule}>{rule}</li>
          ))}
        </ul>
        <Button onClick={() => setAccepted(true)}>I understand, continue</Button>
      </div>
    );
  }

  return (
    <form
      className="flex flex-col gap-4"
      onSubmit={(e) => {
        e.preventDefault();
        void submit();
      }}
    >
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-1 text-sm font-bold text-ink">
          What went wrong?
        </legend>
        {REASONS.map((r) => (
          <label
            key={r.value}
            className="flex min-h-12 items-center gap-3 rounded-input border-2 border-ink bg-card px-3 text-base text-ink"
          >
            <input
              type="radio"
              name="reason"
              value={r.value}
              checked={reason === r.value}
              onChange={() => {
                setReason(r.value);
                setError(null);
              }}
              className="size-5 accent-black"
            />
            {r.label}
          </label>
        ))}
      </fieldset>

      <Field
        multiline
        label="Note (optional)"
        value={note}
        maxLength={MAX_NOTE}
        onChange={(e) => setNote(e.target.value)}
      />

      {reason !== null ? (
        <div className="flex flex-col gap-2">
          <p className="text-sm font-bold text-ink">
            {photosNeeded ? "Photos (at least one)" : "Photos (optional)"}
          </p>
          <PhotoPicker uploads={uploads} multiple maxCount={MAX_PHOTOS} />
        </div>
      ) : null}

      {error ? (
        <p
          role="alert"
          className="flex items-start gap-2 text-sm font-bold text-danger"
        >
          <Icon name="warning" size={16} />
          {error}
        </p>
      ) : null}

      <Button
        type="submit"
        loading={submitting}
        disabled={reason === null || uploads.busy}
      >
        Send report
      </Button>
    </form>
  );
}

export default function ReportIssueSheet({
  open,
  onClose,
  ...rest
}: ReportIssueSheetProps) {
  return (
    <Sheet open={open} title="Report an issue" onClose={onClose}>
      <ReportForm onClose={onClose} {...rest} />
    </Sheet>
  );
}
