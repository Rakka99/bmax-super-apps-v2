"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { AlertTriangle, ArrowUpRight, Clock, RotateCcw, Route, TimerReset, Trash2 } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { ConfirmAction } from "@/components/confirm-action";
import { Progress } from "@/components/ui/progress";
import { queueItems } from "@/lib/demo-data";
import { formatDateTime } from "@/lib/format";
import type { QueueItem } from "@/lib/types";

const backoff = [
  { attempt: 1, delay: "30 dtk", status: "done" },
  { attempt: 2, delay: "2 mnt", status: "done" },
  { attempt: 3, delay: "8 mnt", status: "active" },
  { attempt: 4, delay: "32 mnt", status: "next" },
  { attempt: 5, delay: "2 jam", status: "next" },
];

export default function RetryQueuePage() {
  const retryItems = queueItems.filter((item) => item.queue === "RETRY");
  const deadItems = queueItems.filter((item) => item.queue === "DEAD");

  const columns: ColumnDef<QueueItem, any>[] = [
    { accessorKey: "jobId", header: "Job", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.jobId}</span> },
    { accessorKey: "username", header: "Username", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.username}</span> },
    { accessorKey: "attempts", header: "Attempt", cell: ({ row }) => <Badge tone={row.original.attempts >= 4 ? "danger" : "warning"}>{row.original.attempts}x</Badge> },
    { accessorKey: "nextRun", header: "Next run", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.nextRun)}</span> },
    { accessorKey: "priority", header: "Prioritas", cell: ({ row }) => <Badge tone={row.original.priority === "HIGH" ? "danger" : "neutral"}>{row.original.priority}</Badge> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="DATA & INTEGRATION · RETRY"
        title="Retry Queue"
        description="Antrean retry dengan exponential backoff, dead-letter review, dan perlindungan terhadap retry storm. Semua tindakan adalah simulasi."
        icon={<RotateCcw className="h-5 w-5" />}
        actions={
          <>
            <ConfirmAction label="Retry selected" title="Retry job terpilih" description="Job pada queue retry akan dijadwalkan ulang pada attempt berikutnya." message="Job retry terpilih dijadwalkan ulang (simulasi)." confirmLabel="Jadwalkan ulang" />
            <ConfirmAction label="Purge dead" title="Hapus dead-letter" description="Dead-letter hanya boleh dibersihkan setelah review manual. Aksi ini disimulasikan." message="Dead-letter dibersihkan setelah persetujuan admin (simulasi)." confirmLabel="Purge simulasi" variant="danger" tone="danger" icon={<Trash2 className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Retry Menunggu" value={retryItems.length} icon={<TimerReset className="h-4 w-4" />} note="Backoff aktif" tone="amber" />
        <StatCard label="Dead Letter" value={deadItems.length} icon={<AlertTriangle className="h-4 w-4" />} note="Perlu review" tone="red" />
        <StatCard label="Attempt Maksimum" value={5} icon={<Route className="h-4 w-4" />} note="Konfigurasi demo" />
        <StatCard label="Next Retry" value={8} suffix=" mnt" icon={<Clock className="h-4 w-4" />} note="Attempt ke-3" tone="cyan" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Backoff Timeline" description="Exponential backoff 2^n + jitter" className="xl:col-span-2">
          <div className="flex flex-wrap items-center gap-2">
            {backoff.map((step, index) => (
              <React.Fragment key={step.attempt}>
                <div className={`min-w-[92px] rounded-xl border px-3 py-2 text-center ${step.status === "active" ? "border-[color:var(--primary-border-strong)] bg-[var(--primary-soft)]" : step.status === "done" ? "border-[color:var(--success-border)] bg-[var(--success-soft)]" : "border-[color:var(--border)] bg-white/60"}`}>
                  <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Attempt {step.attempt}</p>
                  <p className="mt-0.5 text-sm font-semibold text-[color:var(--text-soft)]">{step.delay}</p>
                  <p className="text-[9px] text-[color:var(--muted-2)]">{step.status}</p>
                </div>
                {index < backoff.length - 1 ? <ArrowUpRight className="h-3.5 w-3.5 rotate-45 text-[color:var(--border-strong)]" /> : null}
              </React.Fragment>
            ))}
          </div>
          <div className="mt-4 space-y-2">
            {[
              { label: "Success after retry", value: 72, tone: "green" as const },
              { label: "Dead-letter rate", value: 6.8, tone: "red" as const },
              { label: "Average retry latency", value: 42, tone: "amber" as const },
            ].map((item) => (
              <div key={item.label}>
                <div className="mb-1 flex justify-between text-[10px]"><span className="font-semibold text-[color:var(--text-soft)]">{item.label}</span><span className="text-[color:var(--muted-2)]">{item.value}%</span></div>
                <Progress value={item.value} tone={item.tone} className="h-1.5" />
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Kebijakan Retry" description="Proteksi provider">
          <ul className="space-y-2 text-[10px] leading-4 text-[color:var(--muted)]">
            <li className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2">Maksimal 5 attempt sebelum dead-letter.</li>
            <li className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2">Jitter mencegah retry storm pada provider.</li>
            <li className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2">Circuit breaker aktif jika error rate &gt; 10%.</li>
            <li className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2">Tidak ada retry otomatis ke API produksi dari prototype.</li>
          </ul>
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Antrean Retry & Dead Letter" description="Review per job" noPadding contentClassName="p-4">
        <Tabs defaultValue="retry">
          <TabsList>
            <TabsTrigger value="retry">Retry ({retryItems.length})</TabsTrigger>
            <TabsTrigger value="dead">Dead letter ({deadItems.length})</TabsTrigger>
          </TabsList>
          <TabsContent value="retry"><DataTable data={retryItems} columns={columns} searchPlaceholder="Cari job retry..." pageSize={8} /></TabsContent>
          <TabsContent value="dead"><DataTable data={deadItems} columns={columns} searchPlaceholder="Cari dead-letter..." pageSize={8} /></TabsContent>
        </Tabs>
      </SectionCard>
    </div>
  );
}
