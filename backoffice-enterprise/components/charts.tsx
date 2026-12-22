"use client";

import * as React from "react";
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { formatCompactCurrency, formatNumber } from "@/lib/format";

export const CHART_COLORS = ["var(--primary)", "var(--cyan)", "var(--success)", "var(--warning)", "var(--violet)", "var(--danger)"];

const axisStyle = { fontSize: 10, fill: "var(--muted-2)" } as const;
const tooltipProps = {
  contentStyle: {
    border: "1px solid var(--glass-border)",
    borderRadius: 12,
    background: "var(--surface)",
    boxShadow: "0 18px 38px -20px var(--shadow-color)",
    fontSize: 11,
    color: "var(--text)",
  },
  labelStyle: { fontSize: 10, color: "var(--muted)", marginBottom: 4 },
  itemStyle: { fontSize: 11, padding: 0 },
} as const;

type Series = { key: string; label: string; color: string };

export function AreaTrend({
  data,
  xKey,
  series,
  height = 250,
  format = "number",
  stacked = false,
}: {
  data: Record<string, string | number>[];
  xKey: string;
  series: Series[];
  height?: number;
  format?: "number" | "currency" | "compact";
  stacked?: boolean;
}) {
  const id = React.useId().replaceAll(":", "");
  return (
    <div style={{ width: "100%", height }}>
      <ResponsiveContainer width="100%" height="100%">
        <AreaChart data={data} margin={{ top: 6, right: 8, left: -18, bottom: 0 }}>
          <defs>
            {series.map((item) => (
              <linearGradient key={item.key} id={`${id}-${item.key}`} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor={item.color} stopOpacity={0.28} />
                <stop offset="100%" stopColor={item.color} stopOpacity={0.01} />
              </linearGradient>
            ))}
          </defs>
          <CartesianGrid strokeDasharray="3 3" stroke="var(--chart-grid)" vertical={false} />
          <XAxis dataKey={xKey} tick={axisStyle} axisLine={false} tickLine={false} />
          <YAxis tick={axisStyle} axisLine={false} tickLine={false} tickFormatter={(value) => format === "currency" || format === "compact" ? formatCompactCurrency(Number(value)).replace("Rp ", "") : formatNumber(Number(value))} />
          <Tooltip {...tooltipProps} formatter={(value) => format === "currency" ? formatCompactCurrency(Number(value)) : formatNumber(Number(value))} />
          {series.map((item) => (
            <Area
              key={item.key}
              type="monotone"
              dataKey={item.key}
              name={item.label}
              stroke={item.color}
              strokeWidth={2}
              fill={`url(#${id}-${item.key})`}
              stackId={stacked ? "1" : undefined}
              activeDot={{ r: 3.5, strokeWidth: 2, stroke: "#fff" }}
            />
          ))}
        </AreaChart>
      </ResponsiveContainer>
    </div>
  );
}

export function BarTrend({
  data,
  xKey,
  series,
  height = 250,
  stacked = false,
  layout = "horizontal",
}: {
  data: Record<string, string | number>[];
  xKey: string;
  series: Series[];
  height?: number;
  stacked?: boolean;
  layout?: "horizontal" | "vertical";
}) {
  return (
    <div style={{ width: "100%", height }}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={data} layout={layout} margin={{ top: 6, right: 8, left: layout === "vertical" ? 14 : -18, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="var(--chart-grid)" vertical={layout === "vertical"} horizontal={layout !== "vertical"} />
          {layout === "horizontal" ? (
            <>
              <XAxis dataKey={xKey} tick={axisStyle} axisLine={false} tickLine={false} />
              <YAxis tick={axisStyle} axisLine={false} tickLine={false} />
            </>
          ) : (
            <>
              <XAxis type="number" tick={axisStyle} axisLine={false} tickLine={false} />
              <YAxis type="category" dataKey={xKey} width={86} tick={axisStyle} axisLine={false} tickLine={false} />
            </>
          )}
          <Tooltip {...tooltipProps} formatter={(value) => formatNumber(Number(value))} />
          {series.map((item) => (
            <Bar key={item.key} dataKey={item.key} name={item.label} fill={item.color} radius={[6, 6, 0, 0]} stackId={stacked ? "1" : undefined} maxBarSize={28} />
          ))}
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

export function LineTrend({
  data,
  xKey,
  series,
  height = 240,
  format = "number",
}: {
  data: Record<string, string | number>[];
  xKey: string;
  series: Series[];
  height?: number;
  format?: "number" | "percent";
}) {
  return (
    <div style={{ width: "100%", height }}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={data} margin={{ top: 6, right: 8, left: -18, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="var(--chart-grid)" vertical={false} />
          <XAxis dataKey={xKey} tick={axisStyle} axisLine={false} tickLine={false} />
          <YAxis tick={axisStyle} axisLine={false} tickLine={false} />
          <Tooltip {...tooltipProps} formatter={(value) => format === "percent" ? `${Number(value).toFixed(1)}%` : formatNumber(Number(value))} />
          {series.map((item) => (
            <Line key={item.key} type="monotone" dataKey={item.key} name={item.label} stroke={item.color} strokeWidth={2} dot={false} activeDot={{ r: 3.5 }} />
          ))}
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
}

export function DonutChart({
  data,
  height = 230,
  centerLabel,
  centerValue,
  format = "number",
}: {
  data: { name: string; value: number; color: string }[];
  height?: number;
  centerLabel?: string;
  centerValue?: string;
  format?: "number" | "currency" | "compact";
}) {
  return (
    <div className="relative" style={{ width: "100%", height }}>
      <ResponsiveContainer width="100%" height="100%">
        <PieChart>
          <Pie data={data} dataKey="value" nameKey="name" innerRadius="62%" outerRadius="86%" paddingAngle={3} strokeWidth={0}>
            {data.map((entry) => <Cell key={entry.name} fill={entry.color} />)}
          </Pie>
          <Tooltip {...tooltipProps} formatter={(value) => format === "compact" ? formatCompactCurrency(Number(value)) : formatNumber(Number(value))} />
        </PieChart>
      </ResponsiveContainer>
      <div className="absolute inset-x-0 bottom-0 flex flex-wrap items-center justify-center gap-3">
        {data.map((entry) => (
          <span key={entry.name} className="inline-flex items-center gap-1.5 text-[10px] text-[color:var(--muted)]">
            <span className="h-1.5 w-1.5 rounded-full" style={{ background: entry.color }} />
            {entry.name}
          </span>
        ))}
      </div>
      {centerValue ? (
        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center pb-6">
          <span className="text-lg font-semibold tracking-tight text-[color:var(--text)]">{centerValue}</span>
          {centerLabel ? <span className="mt-0.5 text-[9px] font-medium uppercase tracking-[0.12em] text-[color:var(--muted-2)]">{centerLabel}</span> : null}
        </div>
      ) : null}
    </div>
  );
}

export function LiveMetricChart({
  label,
  color,
  initial,
  variance = 4,
  max = 100,
  height = 170,
}: {
  label: string;
  color: string;
  initial: number;
  variance?: number;
  max?: number;
  height?: number;
}) {
  const [data, setData] = React.useState(() =>
    Array.from({ length: 20 }, (_, index) => ({ time: `${index + 1}`, value: Math.max(0, Math.min(max, initial + Math.sin(index / 2.4) * variance + (index % 3) * 0.8)) })),
  );

  React.useEffect(() => {
    const timer = window.setInterval(() => {
      setData((current) => {
        const last = current[current.length - 1]?.value ?? initial;
        const next = Math.max(0, Math.min(max, last + (Math.random() - 0.48) * variance));
        return [...current.slice(1), { time: String(Number(current[current.length - 1]?.time ?? 0) + 1), value: Number(next.toFixed(1)) }];
      });
    }, 2200);
    return () => window.clearInterval(timer);
  }, [initial, max, variance]);

  return <AreaTrend data={data} xKey="time" series={[{ key: "value", label, color }]} height={height} />;
}
