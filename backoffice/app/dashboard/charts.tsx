import type { ReactNode } from "react";

const numberFormatter = new Intl.NumberFormat("id-ID");
const compactFormatter = new Intl.NumberFormat("id-ID", {
  maximumFractionDigits: 1,
});
const percentFormatter = new Intl.NumberFormat("id-ID", {
  maximumFractionDigits: 1,
});

const COMPACT_UNITS = [
  { size: 1_000_000_000, suffix: "M" },
  { size: 1_000_000, suffix: "jt" },
  { size: 1_000, suffix: "rb" },
] as const;

function compact(value: number) {
  const abs = Math.abs(value);
  const unit = COMPACT_UNITS.find((candidate) => abs >= candidate.size);

  return unit
    ? `${compactFormatter.format(value / unit.size)} ${unit.suffix}`
    : numberFormatter.format(value);
}

export function formatCompact(value: number) {
  return `Rp ${compact(value)}`;
}

export function DonutChart({
  paid,
  unpaid,
  totalLabel,
}: {
  paid: number;
  unpaid: number;
  totalLabel: string;
}) {
  const total = paid + unpaid;
  const paidPercent = total > 0 ? (paid / total) * 100 : 0;
  const unpaidPercent = total > 0 ? 100 - paidPercent : 0;
  const background =
    total > 0
      ? `conic-gradient(from -130deg, #38bdf8 0deg ${(paidPercent / 100) * 260}deg, #fbbf24 ${(paidPercent / 100) * 260}deg 260deg, #12335a 260deg 360deg)`
      : "#12335a";

  return (
    <div className="donut-layout">
      <ul className="donut-legend">
        <li>
          <span className="legend-dot legend-dot-primary" aria-hidden="true" />
          <span>Lunas</span>
          <strong>{numberFormatter.format(paid)}</strong>
          <em>{percentFormatter.format(paidPercent)}%</em>
        </li>
        <li>
          <span className="legend-dot legend-dot-amber" aria-hidden="true" />
          <span>Belum bayar</span>
          <strong>{numberFormatter.format(unpaid)}</strong>
          <em>{percentFormatter.format(unpaidPercent)}%</em>
        </li>
      </ul>

      <div
        className="donut"
        role="img"
        aria-label={`Komposisi tagihan: ${numberFormatter.format(paid)} lunas dan ${numberFormatter.format(unpaid)} belum bayar`}
        style={{ background }}
      >
        <div className="donut-hole">
          <span>Total tagihan</span>
          <strong>{totalLabel}</strong>
        </div>
      </div>
    </div>
  );
}

export function RateBars({
  rows,
}: {
  rows: Array<{ label: string; value: number }>;
}) {
  return (
    <ul className="rate-bars">
      {rows.map((row) => (
        <li key={row.label}>
          <div className="rate-bar-head">
            <span>{row.label}</span>
            <strong>{percentFormatter.format(row.value)}%</strong>
          </div>
          <div className="rate-track">
            <div
              className="rate-fill"
              style={{ width: `${Math.min(100, Math.max(0, row.value))}%` }}
            />
          </div>
        </li>
      ))}
    </ul>
  );
}

export function QuarterBars({
  rows,
  formatter,
}: {
  rows: Array<{ label: string; value: number }>;
  formatter: (value: number) => string;
}) {
  const max = Math.max(...rows.map((row) => row.value), 1);

  return (
    <div className="quarter-bars">
      {rows.map((row) => (
        <div className="quarter-column" key={row.label}>
          <span className="quarter-value">{formatter(row.value)}</span>
          <div className="quarter-track">
            <div
              className="quarter-fill"
              style={{ height: `${(row.value / max) * 100}%` }}
            />
          </div>
          <span className="quarter-label">{row.label}</span>
        </div>
      ))}
    </div>
  );
}

export function StatIcon({ name }: { name: string }) {
  const paths: Record<string, ReactNode> = {
    users: (
      <>
        <circle cx="9" cy="8" r="3.2" />
        <path d="M3.5 19c.6-3 2.8-4.8 5.5-4.8s4.9 1.8 5.5 4.8" />
        <path d="M16 8.4a2.6 2.6 0 1 1 0 5.2" />
        <path d="M17.6 19c-.2-1.5-.7-2.7-1.5-3.6 2.3-.2 4.1 1.3 4.6 3.6" />
      </>
    ),
    badge: (
      <>
        <path d="M6 4h12v7a6 6 0 0 1-12 0z" />
        <path d="M9 17v3l3-2 3 2v-3" />
        <path d="M9.5 8.5l2 2 3.5-3.5" />
      </>
    ),
    receipt: (
      <>
        <path d="M6 3h12v18l-3-2-3 2-3-2-3 2z" />
        <path d="M9 8h6M9 12h6M9 16h3" />
      </>
    ),
    check: (
      <>
        <circle cx="12" cy="12" r="8.5" />
        <path d="M8.5 12.2l2.4 2.4 4.6-4.8" />
      </>
    ),
    alert: (
      <>
        <path d="M12 4l8.5 15h-17z" />
        <path d="M12 9v4.5M12 16.5v.5" />
      </>
    ),
    percent: (
      <>
        <path d="M6 18L18 6" />
        <circle cx="7.5" cy="7.5" r="2.5" />
        <circle cx="16.5" cy="16.5" r="2.5" />
      </>
    ),
    wallet: (
      <>
        <rect x="3.5" y="6" width="17" height="13" rx="3" />
        <path d="M3.5 10h17" />
        <circle cx="16.5" cy="14.5" r="1.2" />
      </>
    ),
  };

  return (
    <svg
      className="stat-icon"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.7"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name] ?? paths.receipt}
    </svg>
  );
}
