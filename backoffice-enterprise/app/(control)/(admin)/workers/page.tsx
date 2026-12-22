"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Activity, AlertTriangle, Clock, Cpu, Play, RotateCcw, Server, Workflow } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { AreaTrend } from "@/components/charts";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { ConfirmAction } from "@/components/confirm-action";
import { workers, syncJobs, inquiryHourly } from "@/lib/demo-data";
import { formatNumber, formatTime } from "@/lib/format";
import type { SyncJob } from "@/lib/types";

export default function WorkersPage() {
  const columns: ColumnDef<SyncJob, any>[] = [
    { accessorKey: "jobId", header: "Job", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.jobId}</span> },
    { accessorKey: "username", header: "Username", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.username}</span> },
    { accessorKey: "type", header: "Tipe", cell: ({ row }) => <Badge tone="neutral">{row.original.type}</Badge> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "latency", header: "Latency", cell: ({ row }) => `${row.original.latency} ms` },
    { accessorKey: "updatedAt", header: "Update", cell: ({ row }) => <span className="text-[10px]">{formatTime(row.original.updatedAt)}</span> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · WORKERS"
        title="Worker Monitoring"
        description="Heartbeat, queue depth, throughput, dan kegagalan worker inquiry, billing, retry, serta scheduler."
        icon={<Cpu className="h-5 w-5" />}
        actions={
          <>
            <Badge tone={workers.some((worker) => worker.status === "DEGRADED") ? "warning" : "success"}>
              <span className="h-1.5 w-1.5 rounded-full bg-current" /> {workers.filter((worker) => worker.status === "RUNNING").length}/{workers.length} healthy
            </Badge>
            <ConfirmAction label="Restart worker" title="Restart worker" description="Restart worker memerlukan konfirmasi dan audit. Aksi ini disimulasikan pada prototype." message="Restart worker demo dicatat; tidak ada proses produksi yang dihentikan." confirmLabel="Restart simulasi" variant="danger" tone="danger" icon={<RotateCcw className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Worker Running" value={workers.filter((worker) => worker.status === "RUNNING").length} icon={<Server className="h-4 w-4" />} note="Dari 4 worker" tone="green" />
        <StatCard label="Processed" value={workers.reduce((sum, worker) => sum + worker.processed, 0)} icon={<Workflow className="h-4 w-4" />} note="Hari ini · demo" />
        <StatCard label="Queue Depth" value={workers.reduce((sum, worker) => sum + worker.queue, 0)} icon={<Activity className="h-4 w-4" />} note="Retry worker 174" tone="amber" />
        <StatCard label="Failed" value={workers.reduce((sum, worker) => sum + worker.failed, 0)} icon={<AlertTriangle className="h-4 w-4" />} note="Perlu retry" tone="red" />
      </div>

      <div className="mt-4 grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        {workers.map((worker) => (
          <SectionCard key={worker.id} title={worker.name} description={`Heartbeat ${worker.heartbeat}`} action={<StatusBadge status={worker.status} />}>
            <div className="flex items-end justify-between">
              <div>
                <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Processed</p>
                <p className="text-lg font-semibold text-[color:var(--text)]">{formatNumber(worker.processed)}</p>
              </div>
              <div className="text-right">
                <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Queue</p>
                <p className="text-lg font-semibold text-[color:var(--warning-strong)]">{worker.queue}</p>
              </div>
            </div>
            <div className="mt-2">
              <div className="mb-1 flex justify-between text-[9px]"><span className="text-[color:var(--muted-2)]">Success rate</span><span className="font-semibold text-[color:var(--text-soft)]">{((worker.processed / (worker.processed + worker.failed)) * 100).toFixed(1)}%</span></div>
              <Progress value={(worker.processed / (worker.processed + worker.failed)) * 100} tone={worker.status === "DEGRADED" ? "amber" : "green"} className="h-1.5" />
            </div>
            <p className="mt-2 text-[9px] text-[color:var(--muted-2)]">Latency {worker.latency} ms · failed {worker.failed}</p>
          </SectionCard>
        ))}
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Inquiry Throughput" description="Sukses vs gagal" className="xl:col-span-2">
          <AreaTrend data={inquiryHourly} xKey="hour" height={240} series={[{ key: "success", label: "Success", color: "var(--success)" }, { key: "failed", label: "Failed", color: "var(--danger)" }]} />
        </SectionCard>
        <SectionCard title="Worker Health" description="Kontrol dan batasan">
          <div className="space-y-2">
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Restart otomatis</span><Badge tone="warning">Nonaktif</Badge></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Concurrency</span><span className="text-[10px] font-semibold">4</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Timeout</span><span className="text-[10px] font-semibold">30 dtk</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Backoff</span><span className="text-[10px] font-semibold">Exponential</span></div>
          </div>
          <ConfirmAction label="Clear stale job" title="Bersihkan stale job" description="Job yang melewati batas waktu akan dipindahkan ke dead-letter setelah validasi." message="12 stale job dipindahkan ke dead-letter (simulasi)." confirmLabel="Bersihkan simulasi" variant="danger" tone="danger" icon={<Clock className="h-3.5 w-3.5" />} />
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Job Worker" description="Aktivitas worker terbaru" noPadding contentClassName="p-4">
        <DataTable data={syncJobs} columns={columns} searchPlaceholder="Cari job, username..." pageSize={8} />
      </SectionCard>
    </div>
  );
}
