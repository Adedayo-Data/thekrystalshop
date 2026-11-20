import type { HTMLAttributes } from "react";

export default function Card({
  className = "",
  ...rest
}: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      {...rest}
      className={`rounded-card border-2 border-ink bg-card p-4 ${className}`}
    />
  );
}
