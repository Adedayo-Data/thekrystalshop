import Button from "./Button";
import Sheet from "./Sheet";

type ConfirmDialogProps = {
  open: boolean;
  title: string;
  text: string;
  confirmLabel?: string;
  cancelLabel?: string;
  loading?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
};

export default function ConfirmDialog({
  open,
  title,
  text,
  confirmLabel = "Confirm",
  cancelLabel = "Cancel",
  loading = false,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  return (
    <Sheet open={open} title={title} onClose={onCancel}>
      <p className="mb-4 text-base text-ink-soft">{text}</p>
      <div className="flex flex-col gap-2">
        <Button onClick={onConfirm} loading={loading}>
          {confirmLabel}
        </Button>
        <Button variant="secondary" onClick={onCancel} disabled={loading}>
          {cancelLabel}
        </Button>
      </div>
    </Sheet>
  );
}
