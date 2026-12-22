import * as React from "react";
import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "@/lib/utils";

const badgeVariants = cva(
  "inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-[11px] font-semibold tracking-wide",
  {
    variants: {
      tone: {
        neutral: "border-[color:var(--border)] bg-[var(--surface-soft)] text-[color:var(--muted)]",
        info: "border-[color:var(--primary-border)] bg-[var(--primary-soft)] text-[color:var(--primary-strong)]",
        success: "border-[color:var(--success-border)] bg-[var(--success-soft)] text-[color:var(--success-strong)]",
        warning: "border-[color:var(--warning-border)] bg-[var(--warning-soft)] text-[color:var(--warning-strong)]",
        danger: "border-[color:var(--danger-border)] bg-[var(--danger-soft)] text-[color:var(--danger-strong)]",
        violet: "border-[color:var(--violet-border)] bg-[var(--violet-soft)] text-[color:var(--violet-strong)]",
        navy: "border-[color:var(--navy-soft)] bg-[var(--navy)] text-[color:var(--primary-soft)]",
      },
    },
    defaultVariants: { tone: "neutral" },
  },
);

export interface BadgeProps
  extends React.HTMLAttributes<HTMLSpanElement>,
    VariantProps<typeof badgeVariants> {}

export function Badge({ className, tone, ...props }: BadgeProps) {
  return <span className={cn(badgeVariants({ tone }), className)} {...props} />;
}

export function statusTone(status: string) {
  const normalized = status.toUpperCase();
  if (["PAID", "SETTLED", "SUCCESS", "ONLINE", "RUNNING", "AKTIF", "BERHASIL", "RESOLVED", "HEALTHY", "STABLE"].includes(normalized)) return "success" as const;
  if (["UNPAID", "PENDING", "WAITING", "IDLE", "DEGRADED", "WARNING", "RETRY", "MONITORING", "INVESTIGATING"].includes(normalized)) return "warning" as const;
  if (["FAILED", "VOID", "OFFLINE", "STOPPED", "CRITICAL", "DENIED", "SUSPENDED", "DEAD"].includes(normalized)) return "danger" as const;
  if (["ADMIN", "HIGH", "INFO", "SIMULATED"].includes(normalized)) return "info" as const;
  return "neutral" as const;
}

export function StatusBadge({ status, className }: { status: string; className?: string }) {
  return (
    <Badge tone={statusTone(status)} className={className}>
      <span className="h-1.5 w-1.5 rounded-full bg-current opacity-80" />
      {status.replaceAll("_", " ")}
    </Badge>
  );
}
