type LoadingStateProps = {
  message?: string;
};

export default function LoadingState({ message = "Loading" }: LoadingStateProps) {
  return (
    <div
      role="status"
      aria-live="polite"
      className="flex flex-col items-center justify-center gap-3 px-4 py-10 text-center"
    >
      <span
        className="size-8 animate-spin rounded-full border-4 border-ink border-t-transparent"
        aria-hidden="true"
      />
      <p className="text-base font-semibold text-ink-soft">{message}</p>
    </div>
  );
}
