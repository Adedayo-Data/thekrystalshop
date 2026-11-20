import { Link } from "react-router";

type EmptyStateProps = {
  title: string;
  text: string;
  action?: { label: string; to: string };
};

export default function EmptyState({ title, text, action }: EmptyStateProps) {
  return (
    <div className="flex flex-col items-center gap-2 rounded-card border-2 border-dashed border-ink bg-card px-4 py-8 text-center">
      <h2 className="text-lg font-bold text-ink">{title}</h2>
      <p className="text-base text-ink-soft">{text}</p>
      {action ? (
        <Link
          to={action.to}
          className="mt-2 inline-flex min-h-12 items-center justify-center rounded-full border-2 border-ink bg-ink px-6 py-2 text-base font-bold text-white hard-offset"
        >
          {action.label}
        </Link>
      ) : null}
    </div>
  );
}
