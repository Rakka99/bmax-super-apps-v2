"use client";

import * as React from "react";
import { formatCompactCurrency, formatCurrency, formatNumber, formatPercent } from "@/lib/format";

type Format = "number" | "currency" | "compact" | "percent" | "decimal";

export function CountUp({
  value,
  format = "number",
  decimals = 0,
  duration = 900,
  prefix = "",
  suffix = "",
}: {
  value: number;
  format?: Format;
  decimals?: number;
  duration?: number;
  prefix?: string;
  suffix?: string;
}) {
  const [current, setCurrent] = React.useState(0);

  React.useEffect(() => {
    const reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reduce) {
      setCurrent(value);
      return;
    }
    let frame = 0;
    const start = performance.now();
    const tick = (now: number) => {
      const progress = Math.min(1, (now - start) / duration);
      const eased = 1 - Math.pow(1 - progress, 3);
      setCurrent(value * eased);
      if (progress < 1) frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [value, duration]);

  const display =
    format === "currency"
      ? formatCurrency(Math.round(current))
      : format === "compact"
        ? formatCompactCurrency(current)
        : format === "percent"
          ? formatPercent(current, decimals || 1)
          : format === "decimal"
            ? current.toFixed(decimals).replace(".", ",")
            : formatNumber(Math.round(current));

  return <span className="tabular-nums">{prefix}{display}{suffix}</span>;
}
