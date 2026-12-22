import * as React from "react";
import { cn } from "@/lib/utils";

export function Progress({ value, className, tone = "blue" }: { value: number; className?: string; tone?: "blue" | "green" | "amber" | "red" | "violet" }) {
  const colors = {
    blue: "from-[var(--primary)] to-[var(--cyan)]",
    green: "from-[var(--success)] to-[var(--success-bright)]",
    amber: "from-[var(--warning)] to-[var(--warning)]",
    red: "from-[var(--danger)] to-[var(--danger)]",
    violet: "from-[var(--violet)] to-[var(--violet-bright)]",
  };
  return (
    <div className={cn("h-2 w-full overflow-hidden rounded-full bg-[var(--border)]", className)}>
      <div
        className={cn("h-full rounded-full bg-gradient-to-r transition-[width] duration-700", colors[tone])}
        style={{ width: `${Math.min(100, Math.max(0, value))}%` }}
      />
    </div>
  );
}

export function Separator({ className }: { className?: string }) {
  return <div className={cn("h-px w-full bg-[var(--border)]", className)} />;
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("animate-pulse rounded-lg bg-[var(--border)]", className)} />;
}
