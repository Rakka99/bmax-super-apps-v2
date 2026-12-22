"use client";

import type { ReactNode } from "react";
import { motion } from "motion/react";
import { ArrowDownRight, ArrowUpRight, Minus } from "lucide-react";
import { CountUp } from "@/components/count-up";
import { cn } from "@/lib/utils";

type Format = "number" | "currency" | "compact" | "percent" | "decimal";

const tones = {
  blue: "border-[var(--primary-border)] bg-[var(--primary-soft)] text-[var(--primary-strong)]",
  cyan: "border-[var(--cyan-border)] bg-[var(--cyan-soft)] text-[var(--cyan)]",
  green: "border-[var(--success-border)] bg-[var(--success-soft)] text-[var(--success-strong)]",
  amber: "border-[var(--warning-border)] bg-[var(--warning-soft)] text-[var(--warning-strong)]",
  red: "border-[var(--danger-border)] bg-[var(--danger-soft)] text-[var(--danger-strong)]",
  violet: "border-[var(--violet-border)] bg-[var(--violet-soft)] text-[var(--violet-strong)]",
} as const;

export function StatCard({
  label,
  value,
  format = "number",
  decimals = 0,
  prefix,
  suffix,
  icon,
  delta,
  note,
  tone = "blue",
  highlight = false,
  className,
}: {
  label: string;
  value: number;
  format?: Format;
  decimals?: number;
  prefix?: string;
  suffix?: string;
  icon: ReactNode;
  delta?: number;
  note?: string;
  tone?: keyof typeof tones;
  highlight?: boolean;
  className?: string;
}) {
  const positive = (delta ?? 0) > 0;
  const negative = (delta ?? 0) < 0;

  return (
    <motion.div
      whileHover={{ y: -3 }}
      whileTap={{ scale: 0.995 }}
      transition={{ type: "spring", stiffness: 320, damping: 24 }}
      style={highlight ? { background: "linear-gradient(135deg, var(--primary-strong) 0%, var(--primary) 55%, var(--cyan) 100%)" } : undefined}
      className={cn(
        "glass-card group relative overflow-hidden rounded-2xl p-4 transition-shadow duration-300 hover:shadow-[0_24px_50px_-30px_var(--shadow-color)]",
        highlight && "border-white/20 text-white shadow-[0_18px_42px_-22px_var(--shadow-color)]",
        className,
      )}
    >
      {highlight ? <span className="pointer-events-none absolute -right-8 -top-10 h-28 w-28 rounded-full border border-white/15" /> : null}
      <div className="relative flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className={cn("text-[10px] font-semibold uppercase tracking-[0.12em]", highlight ? "text-white/65" : "text-[color:var(--muted-2)]")}>{label}</p>
          <p className={cn("metric-value mt-1.5 text-[22px] font-semibold leading-7", highlight ? "text-white" : "text-[color:var(--text-strong)]")}>
            <CountUp value={value} format={format} decimals={decimals} prefix={prefix} suffix={suffix} />
          </p>
        </div>
        <div className={cn("flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border", highlight ? "border-white/20 bg-white/10 text-white" : tones[tone])}>{icon}</div>
      </div>

      <div className="relative mt-3 flex items-center gap-2">
        {typeof delta === "number" ? (
          <span
            className={cn(
              "inline-flex items-center gap-0.5 rounded-md px-1.5 py-0.5 text-[10px] font-semibold",
              highlight
                ? "bg-white/15 text-white"
                : positive
                  ? "bg-[var(--success-soft)] text-[var(--success-strong)]"
                  : negative
                    ? "bg-[var(--danger-soft)] text-[var(--danger-strong)]"
                    : "bg-[var(--surface-soft)] text-[var(--muted)]",
            )}
          >
            {positive ? <ArrowUpRight className="h-3 w-3" /> : negative ? <ArrowDownRight className="h-3 w-3" /> : <Minus className="h-3 w-3" />}
            {Math.abs(delta).toFixed(1).replace(".", ",")}%
          </span>
        ) : null}
        {note ? <span className={cn("truncate text-[10px]", highlight ? "text-white/60" : "text-[color:var(--muted-2)]")}>{note}</span> : null}
      </div>
    </motion.div>
  );
}
