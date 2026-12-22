"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Activity, ArrowUpRight, Clock, Gauge, Timer, TrendingUp } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { AreaTrend, BarTrend, LineTrend } from "@/components/charts";
import { Badge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { DemoButton } from "@/components/demo-button";

type Endpoint = { endpoint: string; method: string; calls: number; p50: number; p95: number; errorRate: number };

const endpoints: Endpoint[] = [
  { endpoint: "/api/inquiry", method: "POST", calls: 18420, p50: 182, p95: 820, errorRate: 0.8 },
  { endpoint: "/api/billings", method: "GET", calls: 9840, p50: 96, p95: 310, errorRate: 0.2 },
  { endpoint: "/api/customers", method: "GET", calls: 7420, p50: 64, p95: 210, errorRate: 0.1 },
  { endpoint: "/api/payments", method: "POST", calls: 4210, p50: 124, p95: 480, errorRate: 0.4 },
  { endpoint: "/api/reports", method: "GET", calls: 1284, p50: 420, p95: 1900, errorRate: 1.2 },
  { endpoint: "/api/gps/live", method: "GET", calls: 3120, p50: 72, p95: 240, errorRate: 0.2 },
];

const latency = Array.from({ length: 12 }, (_, index) => ({ time: `${String(8 + index).padStart(2, "0")}:00`, p50: 120 + (index * 7) % 60, p95: 380 + (index * 23) % 220, p99: 720 + (index * 37) % 380 }));
const throughput = Array.from({ length: 12 }, (_, index) => ({ time: `${String(8 + index).padStart(2, "0")}:00`, success: 420 + (index * 37) % 220, error: 2 + index % 8 }));

export default function PerformancePage() {
  const columns: ColumnDef<Endpoint, any>[] = [
    { accessorKey: "endpoint", header: "Endpoint", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.endpoint}</span> },
    { accessorKey: "method", header: "Method", cell: ({ row }) => <Badge tone={row.original.method === "POST" ? "violet" : "info"}>{row.original.method}</Badge> },
    { accessorKey: "calls", header: "Calls", cell: ({ row }) => new Intl.NumberFormat("id-ID").format(row.original.calls) },
    { accessorKey: "p50", header: "p50", cell: ({ row }) => `${row.original.p50} ms` },
    { accessorKey: "p95", header: "p95", cell: ({ row }) => <span className={row.original.p95 > 800 ? "font-semibold text-[color:var(--danger-strong)]" : "font-semibold text-[color:var(--text-soft)]"}>{row.original.p95} ms</span> },
    { accessorKey: "errorRate", header: "Error", cell: ({ row }) => <Badge tone={row.original.errorRate > 1 ? "warning" : "success"}>{row.original.errorRate}%</Badge> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · PERFORMANCE"
        title="Performance Analytics"
        description="Latensi API, throughput, error rate, dan endpoint teratas. Scope Supervisor dibatasi pada data operasional, tanpa kontrol infrastruktur."
        icon={<Activity className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success">p95 sehat</Badge>
            <DemoButton variant="secondary" size="sm" message="Export performance demo disiapkan sebagai CSV simulasi." title="Export performance">Export <ArrowUpRight className="h-3.5 w-3.5" /></DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Latency p50" value={182} suffix=" ms" icon={<Clock className="h-4 w-4" />} delta={-8.2} note="Median request" tone="green" />
        <StatCard label="Latency p95" value={820} suffix=" ms" icon={<Timer className="h-4 w-4" />} delta={-4.1} note="Target < 1.000 ms" tone="amber" />
        <StatCard label="Throughput" value={1840} suffix=" rpm" icon={<TrendingUp className="h-4 w-4" />} delta={6.4} note="Request per menit" />
        <StatCard label="Error Rate" value={0.8} format="percent" decimals={1} icon={<Gauge className="h-4 w-4" />} delta={-0.3} note="Target < 1%" tone="cyan" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Latency Trend" description="p50 / p95 / p99" className="xl:col-span-2">
          <LineTrend data={latency} xKey="time" height={250} series={[{ key: "p50", label: "p50", color: "var(--success)" }, { key: "p95", label: "p95", color: "var(--primary)" }, { key: "p99", label: "p99", color: "var(--danger)" }]} />
        </SectionCard>
        <SectionCard title="Throughput" description="Sukses vs error">
          <AreaTrend data={throughput} xKey="time" height={250} series={[{ key: "success", label: "Success", color: "var(--success)" }, { key: "error", label: "Error", color: "var(--danger)" }]} />
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Endpoint Performance" description="Top endpoint berdasarkan calls" className="xl:col-span-2" noPadding contentClassName="p-4">
          <DataTable data={endpoints} columns={columns} searchPlaceholder="Cari endpoint..." pageSize={6} />
        </SectionCard>
        <div className="space-y-4">
          <SectionCard title="SLO Status" description="Target operasional">
            <div className="space-y-2.5">
              {[
                ["Availability", 99.9, 99.9],
                ["p95 latency", 96, 95],
                ["Error budget", 72, 80],
                ["Throughput", 88, 75],
              ].map(([label, value, target]) => (
                <div key={String(label)}>
                  <div className="mb-1 flex justify-between text-[10px]"><span className="font-semibold text-[color:var(--text-soft)]">{label}</span><span className="text-[color:var(--muted-2)]">{value}% / target {target}%</span></div>
                  <Progress value={Number(value)} tone={Number(value) >= Number(target) ? "green" : "amber"} className="h-1.5" />
                </div>
              ))}
            </div>
          </SectionCard>
          <SectionCard title="Slowest Endpoint" description="Snapshot demo">
            <p className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">GET /api/reports</p>
            <p className="mt-1 text-2xl font-semibold tracking-tight text-[color:var(--text)]">1.900 ms</p>
            <p className="mt-1 text-[10px] text-[color:var(--muted-2)]">p95 · 1.284 calls · error 1,2%</p>
            <BarTrend data={[{ name: "p50", value: 420 }, { name: "p95", value: 900 }, { name: "p99", value: 1900 }]} xKey="name" height={150} series={[{ key: "value", label: "ms", color: "var(--warning)" }]} />
          </SectionCard>
        </div>
      </div>
    </div>
  );
}
