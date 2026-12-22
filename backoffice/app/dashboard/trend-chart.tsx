"use client";

import { useMemo, useRef, useState, type PointerEvent } from "react";

export type TrendPoint = {
  label: string;
  billed: number;
  paid: number;
};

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

function compactCurrency(value: number) {
  return `Rp ${compact(value)}`;
}

function niceMax(value: number) {
  if (value <= 0) {
    return 1;
  }

  const magnitude = 10 ** Math.floor(Math.log10(value));
  const normalized = value / magnitude;
  const step =
    normalized <= 1 ? 1 : normalized <= 2 ? 2 : normalized <= 5 ? 5 : 10;

  return step * magnitude;
}

type ChartPoint = { x: number; y: number };

/** Catmull-Rom -> cubic Bezier; keeps the line smooth without overshooting wildly. */
function smoothPath(points: ChartPoint[]) {
  if (points.length === 0) {
    return "";
  }

  if (points.length === 1) {
    return `M${points[0].x},${points[0].y}`;
  }

  let path = `M${points[0].x},${points[0].y}`;

  for (let index = 0; index < points.length - 1; index += 1) {
    const previous = points[index - 1] ?? points[index];
    const current = points[index];
    const next = points[index + 1];
    const after = points[index + 2] ?? next;
    const control1X = current.x + (next.x - previous.x) / 6;
    const control1Y = current.y + (next.y - previous.y) / 6;
    const control2X = next.x - (after.x - current.x) / 6;
    const control2Y = next.y - (after.y - current.y) / 6;

    path += ` C${control1X},${control1Y} ${control2X},${control2Y} ${next.x},${next.y}`;
  }

  return path;
}

export function TrendChart({ points }: { points: TrendPoint[] }) {
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const svgRef = useRef<SVGSVGElement>(null);

  const layout = useMemo(() => {
    const width = 760;
    const height = 300;
    const padding = { top: 26, right: 18, bottom: 38, left: 58 };
    const innerWidth = width - padding.left - padding.right;
    const innerHeight = height - padding.top - padding.bottom;
    const maxValue = niceMax(
      Math.max(...points.map((point) => point.billed), 1),
    );
    const stepX = points.length > 1 ? innerWidth / (points.length - 1) : 0;
    const billedPoints = points.map((point, index) => ({
      x: padding.left + index * stepX,
      y: padding.top + innerHeight - (point.billed / maxValue) * innerHeight,
    }));
    const paidPoints = points.map((point, index) => ({
      x: padding.left + index * stepX,
      y: padding.top + innerHeight - (point.paid / maxValue) * innerHeight,
    }));

    return {
      width,
      height,
      padding,
      innerWidth,
      innerHeight,
      maxValue,
      stepX,
      billedPoints,
      paidPoints,
    };
  }, [points]);

  const latest = points.at(-1);
  const previous = points.at(-2);
  const latestRate =
    latest && latest.billed > 0 ? (latest.paid / latest.billed) * 100 : 0;
  const billedDelta =
    latest && previous ? latest.billed - previous.billed : 0;
  const hasData = points.some((point) => point.billed > 0 || point.paid > 0);

  const activePoint =
    activeIndex === null ? null : points[activeIndex] ?? null;
  const activeX = activeIndex === null ? 0 : layout.billedPoints[activeIndex]?.x;
  const activeBilledY =
    activeIndex === null ? 0 : layout.billedPoints[activeIndex]?.y;
  const activePaidY =
    activeIndex === null ? 0 : layout.paidPoints[activeIndex]?.y;

  function handlePointerMove(event: PointerEvent<SVGSVGElement>) {
    if (!svgRef.current || points.length === 0) {
      return;
    }

    const rect = svgRef.current.getBoundingClientRect();
    if (rect.width <= 0) {
      return;
    }

    const svgX = ((event.clientX - rect.left) / rect.width) * layout.width;
    const index = Math.round(
      (svgX - layout.padding.left) / Math.max(layout.stepX, 1),
    );

    setActiveIndex(Math.min(points.length - 1, Math.max(0, index)));
  }

  const tooltipWidth = 184;
  const tooltipHeight = 78;
  const tooltipX =
    activeX === undefined
      ? 0
      : Math.min(
          layout.width - tooltipWidth - 8,
          Math.max(8, activeX > layout.width * 0.64 ? activeX - tooltipWidth - 12 : activeX + 12),
        );

  const firstLabel = points[0]?.label ?? "—";
  const lastLabel = latest?.label ?? "—";

  return (
    <div className="chart-wrap trend-chart">
      <div className="chart-summary">
        <div>
          <span>Tagihan terakhir</span>
          <strong>{compactCurrency(latest?.billed ?? 0)}</strong>
          <em className={billedDelta > 0 ? "is-up" : billedDelta < 0 ? "is-down" : ""}>
            {billedDelta === 0
              ? "stabil"
              : `${billedDelta > 0 ? "▲" : "▼"} ${compactCurrency(Math.abs(billedDelta))}`}
          </em>
        </div>
        <div>
          <span>Lunas terakhir</span>
          <strong>{compactCurrency(latest?.paid ?? 0)}</strong>
          <em>{percentFormatter.format(latestRate)}% dari tagihan</em>
        </div>
        <div>
          <span>Rentang</span>
          <strong>
            {firstLabel} — {lastLabel}
          </strong>
          <em>{points.length} periode</em>
        </div>
      </div>

      <div className="chart-canvas">
        <svg
          ref={svgRef}
          className="chart-svg trend-chart-svg"
          viewBox={`0 0 ${layout.width} ${layout.height}`}
          role="img"
          aria-label={`Grafik tagihan dan pembayaran lunas ${firstLabel} sampai ${lastLabel}`}
          onPointerMove={handlePointerMove}
          onPointerLeave={() => setActiveIndex(null)}
        >
          <defs>
            <linearGradient id="trendArea" x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" stopColor="var(--trend-area)" stopOpacity="0.3" />
              <stop offset="100%" stopColor="var(--trend-area)" stopOpacity="0.015" />
            </linearGradient>
            <linearGradient id="trendBilledLine" x1="0" x2="1" y1="0" y2="0">
              <stop offset="0%" stopColor="var(--trend-line-1)" />
              <stop offset="100%" stopColor="var(--trend-line-1-end)" />
            </linearGradient>
            <linearGradient id="trendPaidLine" x1="0" x2="1" y1="0" y2="0">
              <stop offset="0%" stopColor="var(--trend-line-2)" />
              <stop offset="100%" stopColor="var(--trend-line-2-end)" />
            </linearGradient>
            <filter id="trendGlow" x="-30%" y="-30%" width="160%" height="160%">
              <feGaussianBlur stdDeviation="3" result="blur" />
              <feMerge>
                <feMergeNode in="blur" />
                <feMergeNode in="SourceGraphic" />
              </feMerge>
            </filter>
          </defs>

          {[0, 0.25, 0.5, 0.75, 1].map((tick) => {
            const y =
              layout.padding.top + layout.innerHeight - tick * layout.innerHeight;
            return (
              <g key={tick}>
                <line
                  className="chart-grid-line"
                  x1={layout.padding.left}
                  x2={layout.width - layout.padding.right}
                  y1={y}
                  y2={y}
                />
                <text
                  x={layout.padding.left - 10}
                  y={y + 4}
                  textAnchor="end"
                  className="chart-axis-text"
                >
                  {compact(Math.round(layout.maxValue * tick))}
                </text>
              </g>
            );
          })}

          {activeX !== undefined && activePoint ? (
            <line
              className="chart-active-guide"
              x1={activeX}
              x2={activeX}
              y1={layout.padding.top}
              y2={layout.padding.top + layout.innerHeight}
            />
          ) : null}

          <path
            className="chart-area"
            d={`${smoothPath(layout.billedPoints)} L${
              layout.padding.left + layout.innerWidth
            },${layout.padding.top + layout.innerHeight} L${
              layout.padding.left
            },${layout.padding.top + layout.innerHeight} Z`}
            fill="url(#trendArea)"
          />

          <path
            className="chart-line chart-line-billed"
            d={smoothPath(layout.billedPoints)}
            fill="none"
            stroke="url(#trendBilledLine)"
            strokeWidth="3"
            strokeLinecap="round"
            strokeLinejoin="round"
            pathLength={1}
            filter="url(#trendGlow)"
          />
          <path
            className="chart-line chart-line-paid"
            d={smoothPath(layout.paidPoints)}
            fill="none"
            stroke="url(#trendPaidLine)"
            strokeWidth="2.6"
            strokeLinecap="round"
            strokeLinejoin="round"
            pathLength={1}
          />

          {layout.billedPoints.map((point, index) => (
            <circle
              key={`billed-${points[index]?.label}-${index}`}
              className="chart-dot chart-dot-billed"
              cx={point.x}
              cy={point.y}
              r={activeIndex === index ? 5 : 3.4}
              style={{ animationDelay: `${300 + index * 55}ms` }}
            />
          ))}
          {layout.paidPoints.map((point, index) => (
            <circle
              key={`paid-${points[index]?.label}-${index}`}
              className="chart-dot chart-dot-paid"
              cx={point.x}
              cy={point.y}
              r={activeIndex === index ? 4.4 : 3}
              style={{ animationDelay: `${360 + index * 55}ms` }}
            />
          ))}

          {points.map((point, index) => (
            <text
              key={`label-${point.label}-${index}`}
              x={layout.padding.left + index * layout.stepX}
              y={layout.height - 12}
              textAnchor="middle"
              className={`chart-axis-text chart-x-label${activeIndex === index ? " is-active" : ""}`}
            >
              {point.label}
            </text>
          ))}

          {!hasData ? (
            <text
              x={layout.width / 2}
              y={layout.padding.top + layout.innerHeight / 2}
              textAnchor="middle"
              className="chart-empty-text"
            >
              Belum ada tagihan pada rentang ini
            </text>
          ) : null}

          {activePoint && activeX !== undefined ? (
            <g
              className="chart-tooltip"
              transform={`translate(${tooltipX},${layout.padding.top + 4})`}
              pointerEvents="none"
            >
              <rect width={tooltipWidth} height={tooltipHeight} rx="10" />
              <text x="12" y="19" className="chart-tooltip-title">
                {activePoint.label}
              </text>
              <circle cx="14" cy="36" r="3" className="chart-tooltip-dot-billed" />
              <text x="24" y="40" className="chart-tooltip-label">
                Tagihan
              </text>
              <text
                x={tooltipWidth - 12}
                y="40"
                textAnchor="end"
                className="chart-tooltip-value"
              >
                {compactCurrency(activePoint.billed)}
              </text>
              <circle cx="14" cy="56" r="3" className="chart-tooltip-dot-paid" />
              <text x="24" y="60" className="chart-tooltip-label">
                Lunas
              </text>
              <text
                x={tooltipWidth - 12}
                y="60"
                textAnchor="end"
                className="chart-tooltip-value"
              >
                {compactCurrency(activePoint.paid)}
              </text>
            </g>
          ) : null}
        </svg>

        {activePoint ? (
          <div className="chart-screenreader" aria-live="polite">
            {activePoint.label}: tagihan {compactCurrency(activePoint.billed)},
            lunas {compactCurrency(activePoint.paid)}.
          </div>
        ) : null}
      </div>

      <div className="chart-footer">
        <ul className="chart-legend">
          <li>
            <span className="legend-dot legend-dot-primary" aria-hidden="true" />
            Tagihan
          </li>
          <li>
            <span className="legend-dot legend-dot-lime" aria-hidden="true" />
            Lunas
          </li>
        </ul>
        <span className="chart-hint">Arahkan kursor ke titik untuk detail</span>
      </div>
    </div>
  );
}
