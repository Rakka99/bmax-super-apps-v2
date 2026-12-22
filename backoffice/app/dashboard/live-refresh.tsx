"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";

/**
 * Dashboard tetap server-rendered. Refresh ringan ini membuat feed inquiry,
 * audit, ranking, dan angka periode ikut memperbarui diri tanpa websocket baru.
 */
export function LiveRefresh({ intervalMs = 30_000 }: { intervalMs?: number }) {
  const router = useRouter();

  useEffect(() => {
    const interval = window.setInterval(() => {
      if (document.visibilityState === "visible") {
        router.refresh();
      }
    }, intervalMs);

    return () => window.clearInterval(interval);
  }, [intervalMs, router]);

  return (
    <span className="live-refresh" title="Dashboard dimuat ulang otomatis">
      <span className="live-dot" aria-hidden="true" />
      Auto-refresh {Math.round(intervalMs / 1000)} detik
    </span>
  );
}
