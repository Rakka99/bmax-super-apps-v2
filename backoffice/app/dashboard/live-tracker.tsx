"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import type { LiveInquiryItem } from "./dashboard-sections";

function formatElapsed(ms: number) {
  const total = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  return [hours, minutes, seconds]
    .map((part) => String(part).padStart(2, "0"))
    .join(":");
}

function formatTime(value: string | null) {
  if (!value) return "—";
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) return "—";
  return new Intl.DateTimeFormat("id-ID", {
    hour: "2-digit",
    minute: "2-digit",
    timeZone: "Asia/Jakarta",
  }).format(new Date(parsed));
}

export function LiveTracker({ items }: { items: LiveInquiryItem[] }) {
  const [now, setNow] = useState<number | null>(null);
  const latest = items[0] ?? null;
  const latestAt = latest?.queriedAt ? Date.parse(latest.queriedAt) : null;
  const previous = items.slice(1, 4);

  useEffect(() => {
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);

  const elapsed =
    now !== null && latestAt !== null && Number.isFinite(latestAt)
      ? Math.max(0, now - latestAt)
      : null;

  return (
    <div className="dash-tracker">
      <div className="dash-tracker-active">
        <div className="dash-tracker-label">
          <span className="dash-live-dot" aria-hidden="true" />
          Live inquiry
        </div>
        <p className="dash-tracker-project">
          {latest?.idpel ? `IDPEL ${latest.idpel}` : "Belum ada inquiry"}
        </p>
        <div className="dash-tracker-timer" aria-live="off">
          {elapsed === null ? "—" : formatElapsed(elapsed)}
        </div>
        <p className="dash-tracker-caption">
          Sejak inquiry terakhir
          {latest?.validationStatus ? ` · ${latest.validationStatus}` : ""}
        </p>
        <Link className="dash-tracker-btn" href="/dashboard/monitoring">
          Buka monitoring
        </Link>
      </div>

      <div className="dash-tracker-list">
        <div className="dash-tracker-list-head">
          <span>Inquiry sebelumnya</span>
          <Link href="/dashboard/monitoring">Lihat semua</Link>
        </div>
        {previous.length ? (
          previous.map((item) => (
            <div className="dash-tracker-row" key={item.id}>
              <span className="dash-tracker-avatar" aria-hidden="true">
                {(item.idpel || "?").slice(-3)}
              </span>
              <div>
                <strong>{item.idpel || "—"}</strong>
                <span>{item.validationStatus || item.providerStatus || "—"}</span>
              </div>
              <em>{formatTime(item.queriedAt)}</em>
            </div>
          ))
        ) : (
          <p className="dash-empty">Belum ada inquiry lain.</p>
        )}
      </div>
    </div>
  );
}
