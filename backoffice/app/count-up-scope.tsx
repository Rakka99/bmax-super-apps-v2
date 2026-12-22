"use client";

import { useEffect } from "react";
import { usePathname } from "next/navigation";

type CountFormat =
  | "number"
  | "currency"
  | "compact-currency"
  | "percent"
  | "decimal";

const numberFormatter = new Intl.NumberFormat("id-ID", {
  maximumFractionDigits: 0,
});
const currencyFormatter = new Intl.NumberFormat("id-ID", {
  style: "currency",
  currency: "IDR",
  maximumFractionDigits: 0,
});
const compactCurrencyFormatter = new Intl.NumberFormat("id-ID", {
  style: "currency",
  currency: "IDR",
  notation: "compact",
  maximumFractionDigits: 1,
});
const decimalFormatter = new Intl.NumberFormat("id-ID", {
  maximumFractionDigits: 1,
});

function formatValue(value: number, format: CountFormat) {
  switch (format) {
    case "currency":
      return currencyFormatter.format(value);
    case "compact-currency":
      return compactCurrencyFormatter.format(value);
    case "percent":
      return `${decimalFormatter.format(value)}%`;
    case "decimal":
      return decimalFormatter.format(value);
    default:
      return numberFormatter.format(value);
  }
}

function easeOutCubic(progress: number) {
  return 1 - Math.pow(1 - progress, 3);
}

export function CountUpScope() {
  const pathname = usePathname();

  useEffect(() => {
    const media = window.matchMedia("(prefers-reduced-motion: reduce)");
    if (media.matches) return;

    const frames: number[] = [];
    let startFrame = 0;
    let cancelled = false;

    startFrame = requestAnimationFrame(() => {
      if (cancelled) return;
      const elements = Array.from(
        document.querySelectorAll<HTMLElement>("[data-countup]"),
      );

      for (const element of elements) {
        const target = Number(element.dataset.countup);
        if (!Number.isFinite(target)) continue;
        const format = (element.dataset.countupFormat ??
          "number") as CountFormat;
        const duration = 900;
        const startedAt = performance.now();
        element.classList.add("is-counting");
        element.setAttribute("aria-label", formatValue(target, format));

        const tick = (now: number) => {
          const progress = Math.min(1, (now - startedAt) / duration);
          const value = target * easeOutCubic(progress);
          element.textContent = formatValue(value, format);
          if (progress < 1) {
            frames.push(requestAnimationFrame(tick));
          } else {
            element.textContent = formatValue(target, format);
            element.classList.remove("is-counting");
          }
        };

        frames.push(requestAnimationFrame(tick));
      }
    });

    return () => {
      cancelled = true;
      cancelAnimationFrame(startFrame);
      for (const frame of frames) cancelAnimationFrame(frame);
    };
  }, [pathname]);

  return null;
}
