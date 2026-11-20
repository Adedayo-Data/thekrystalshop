import type { MouseEvent, ReactNode } from "react";

type ComingSoonProps = {
  children: ReactNode;
  /** Label figures as sample data, never as real numbers. */
  sample?: boolean;
  className?: string;
};

function swallow(event: MouseEvent<HTMLDivElement>) {
  event.preventDefault();
}

export default function ComingSoon({
  children,
  sample = false,
  className = "",
}: ComingSoonProps) {
  return (
    <div
      aria-disabled="true"
      onClick={swallow}
      className={`relative min-h-11 ${className}`}
    >
      <div className="mb-1 flex flex-wrap gap-2">
        <span className="inline-flex min-h-11 items-center rounded-full border-2 border-ink bg-card px-3 text-xs font-bold text-ink">
          Coming Soon
        </span>
        {sample ? (
          <span className="inline-flex min-h-11 items-center rounded-full border-2 border-ink bg-card px-3 text-xs font-bold text-ink-soft">
            Sample
          </span>
        ) : null}
      </div>
      <div inert className="pointer-events-none opacity-50">
        {children}
      </div>
    </div>
  );
}
