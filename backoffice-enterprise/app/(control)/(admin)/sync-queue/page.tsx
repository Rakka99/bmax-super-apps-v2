"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { AlertTriangle, ArrowUpRight, ListChecks, RefreshCw, RotateCcw, Trash2, Workflow } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Progress } from "@/components/ui/progress";
import { ConfirmAction } from "@/components/confirm-action";
import { queueItems, syncJobs } from "@/lib/demo-data";
import { formatDateTime } from "@/lib/format";
import type { QueueItem } from "@/lib/types";

export default function SyncQueuePage() {
  const [queue, setQueue] = React.useState("INQUIRY");
  const filtered = queueItems.filter((item) => item.queue === queue);

  const columns: ColumnDef<QueueItem, any>[] = [
    { accessorKey: "jobId", header: "Job", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.jobId}</span> },
    { accessorKey: "username", header: "Username", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.username}</span> },
    { accessorKey: "priority", header: "Prioritas", cell: ({ row }) => <Badge tone={row.original.priority === "HIGH" ? "danger" : row.original.priority === "NORMAL" ? "info" : "neutral"}>{row.original.priority}</Badge> },
    { accessorKey: "attempts", header: "Attempt" },
    { accessorKey: "nextRun", header: "Next run", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.nextRun)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="DATA & INTEGRATION · QUEUE"
        title="Sync Queue"
        description="Antrean inquiry, retry, dan dead-letter. Aksi queue pada prototype hanya simulasi dengan konfirmasi dan audit."
        icon={<ListChecks className="h-5 w-5" />}
        actions={
          <>
            <ConfirmAction label="Clear stale" title="Bersihkan job stale" description="Job yang melewati batas waktu akan dipindahkan ke dead-letter setelah validasi." message="12 job stale dipindahkan ke dead-letter (simulasi)." confirmLabel="Bersihkan simulasi" variant="danger" tone="danger" icon={<Trash2 className="h-3.5 w-3.5" />} />
            <ConfirmAction label="Retry semua" title="Retry seluruh job gagal" description="Semua job gagal pada queue terpilih akan dimasukkan kembali dengan backoff." message="Job gagal pada queue terpilih dimasukkan ke retry (simulasi)." confirmLabel="Retry simulasi" />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Queue Inquiry" value={queueItems.filter((item) => item.queue === "INQUIRY").length} icon={<Workflow className="h-4 w-4" />} note="Menunggu worker" />
        <StatCard label="Retry Queue" value={queueItems.filter((item) => item.queue === "RETRY").length} icon={<RotateCcw className="h-4 w-4" />} note="Backoff aktif" tone="amber" />
        <StatCard label="Dead Letter" value={queueItems.filter((item) => item.queue === "DEAD").length} icon={<AlertTriangle className="h-4 w-4" />} note="Perlu review" tone="red" />
        <StatCard label="Processed" value={18420} icon={<RefreshCw className="h-4 w-4" />} note="Hari ini" tone="green" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Queue Depth" description="Snapshot per queue" className="xl:col-span-2">
          <div className="grid gap-3 sm:grid-cols-3">
            {[
              { label: "Inquiry", value: 42, max: 100, tone: "blue" as const },
              { label: "Retry", value: 174, max: 250, tone: "amber" as const },
              { label: "Dead", value: 12, max: 50, tone: "red" as const },
            ].map((item) => (
              <div key={item.label} className="rounded-xl border border-[color:var(--border)] bg-white/60 p-3">
                <div className="flex items-end justify-between"><span className="text-[10px] font-semibold text-[color:var(--muted)]">{item.label}</span><span className="text-lg font-semibold text-[color:var(--text)]">{item.value}</span></div>
                <Progress className="mt-2" value={(item.value / item.max) * 100} tone={item.tone} />
                <p className="mt-1 text-[9px] text-[color:var(--muted-2)]">Kapasitas {item.max} job</p>
              </div>
            ))}
          </div>
          <div className="mt-3 rounded-xl border border-[color:var(--border)] bg-[var(--surface-soft)] p-3 text-[10px] leading-5 text-[color:var(--muted)]">
            Worker menggunakan controlled concurrency 4 dan rate limit 8 request/detik. Retry memakai exponential backoff 2^n dengan jitter.
          </div>
        </SectionCard>
        <SectionCard title="Queue Health" description="Status worker">
          <div className="space-y-2">
            {[
              ["Inquiry worker", "RUNNING", "42 job"],
              ["Retry worker", "DEGRADED", "174 job"],
              ["Dead-letter review", "WARNING", "12 job"],
              ["Scheduler", "RUNNING", "0 job"],
            ].map(([name, status, detail]) => (
              <div key={name} className="flex items-center justify-between rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{name}</p><p className="text-[9px] text-[color:var(--muted-2)]">{detail}</p></div>
                <StatusBadge status={status} />
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Daftar Antrean" description="Filter queue dan pantau job" noPadding contentClassName="p-4">
        <Tabs value={queue} onValueChange={setQueue}>
          <TabsList>
            <TabsTrigger value="INQUIRY">Inquiry ({queueItems.filter((item) => item.queue === "INQUIRY").length})</TabsTrigger>
            <TabsTrigger value="RETRY">Retry ({queueItems.filter((item) => item.queue === "RETRY").length})</TabsTrigger>
            <TabsTrigger value="DEAD">Dead ({queueItems.filter((item) => item.queue === "DEAD").length})</TabsTrigger>
          </TabsList>
          <TabsContent value={queue}>
            <DataTable data={filtered} columns={columns} searchPlaceholder="Cari job, username..." pageSize={8} />
          </TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <SectionCard title="Job Terbaru" description="Sync job yang selesai diproses">
          <div className="space-y-1.5">
            {syncJobs.slice(0, 6).map((job) => (
              <div key={job.id} className="flex items-center gap-2 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className="font-mono text-[9px] font-semibold text-[color:var(--text-soft)]">{job.jobId}</span>
                <span className="min-w-0 flex-1 truncate text-[9px] text-[color:var(--muted-2)]">{job.username} · {job.type}</span>
                <StatusBadge status={job.status} />
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Batasan Queue" description="Demo safety">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Tidak ada job yang dikirim ke worker nyata.</li>
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Clear stale dan retry memerlukan konfirmasi + alasan.</li>
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Setiap aksi simulasi dicatat pada audit trail demo.</li>
          </ul>
          <Button asChild variant="secondary" size="sm" className="mt-3"><a href="/retry-queue">Buka Retry Queue <ArrowUpRight className="h-3.5 w-3.5" /></a></Button>
        </SectionCard>
      </div>
    </div>
  );
}
