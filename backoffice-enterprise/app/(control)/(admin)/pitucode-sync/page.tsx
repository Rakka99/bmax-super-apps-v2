"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Clock,
  Gauge,
  ListChecks,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  Send,
  Settings2,
  Workflow,
  XCircle,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { AreaTrend, BarTrend, DonutChart } from "@/components/charts";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { Progress } from "@/components/ui/progress";
import { ConfirmAction } from "@/components/confirm-action";
import { DemoButton } from "@/components/demo-button";
import { useToast } from "@/components/ui/toast";
import { billers, inquiryHourly, syncJobs } from "@/lib/demo-data";
import { formatNumber, formatTime } from "@/lib/format";import type { SyncJob } from "@/lib/types";

export default function PitucodeSyncPage() {
  const toast = useToast();
  const [running, setRunning] = React.useState(true);
  const [rateLimit, setRateLimit] = React.useState(true);
  const [circuitBreaker, setCircuitBreaker] = React.useState(true);
  const [manualId, setManualId] = React.useState("");

  const success = syncJobs.filter((job) => job.status === "SUCCESS").length;
  const failed = syncJobs.filter((job) => job.status === "FAILED").length;
  const pending = syncJobs.filter((job) => job.status === "PENDING").length;
  const retry = syncJobs.filter((job) => job.status === "RETRY").length;

  const columns: ColumnDef<SyncJob, any>[] = [
    { accessorKey: "jobId", header: "Job", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.jobId}</span> },
    { accessorKey: "username", header: "Username", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.username}</span> },
    { accessorKey: "type", header: "Tipe", cell: ({ row }) => <Badge tone="neutral">{row.original.type}</Badge> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "attempts", header: "Attempt", cell: ({ row }) => row.original.attempts },
    { accessorKey: "latency", header: "Latency", cell: ({ row }) => `${row.original.latency} ms` },
    { accessorKey: "updatedAt", header: "Update", cell: ({ row }) => <span className="text-[10px]">{formatTime(row.original.updatedAt)}</span> },
    { id: "message", header: "Pesan", cell: ({ row }) => <span className="block max-w-[220px] truncate text-[10px] text-[color:var(--muted)]">{row.original.message}</span> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="DATA & INTEGRATION · PITUCODE"
        title="Sinkronisasi Pitucode"
        description="Kontrol inquiry, queue, retry, dan kesehatan provider. Semua panggilan API pada prototype ini disimulasikan; tidak ada request ke Pitucode produksi."
        icon={<RefreshCw className="h-5 w-5" />}
        actions={
          <>
            <Badge tone={running ? "success" : "warning"}><span className={`h-1.5 w-1.5 rounded-full ${running ? "bg-[var(--success)]" : "bg-[var(--warning)]"}`} /> {running ? "Worker berjalan" : "Worker dijeda"}</Badge>
            <Button size="sm" variant={running ? "secondary" : "default"} onClick={() => { setRunning((value) => !value); toast({ title: running ? "Sync dijeda (demo)" : "Sync dilanjutkan (demo)", description: "Perubahan state hanya di browser demo.", tone: running ? "warning" : "success" }); }}>
              {running ? <Pause className="h-3.5 w-3.5" /> : <Play className="h-3.5 w-3.5" />} {running ? "Pause" : "Resume"}
            </Button>
            <ConfirmAction label="Retry failed" title="Retry job gagal" description="Job gagal akan dimasukkan kembali ke retry queue dengan exponential backoff." message={`${failed} job gagal disimulasikan masuk retry queue.`} confirmLabel="Retry simulasi" icon={<RotateCcw className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Inquiry" value={18420} icon={<Workflow className="h-4 w-4" />} delta={4.2} note="Hari ini" />
        <StatCard label="Success" value={18204} icon={<CheckCircle2 className="h-4 w-4" />} delta={0.3} note="99,2% success rate" tone="green" />
        <StatCard label="Failed" value={84} icon={<XCircle className="h-4 w-4" />} delta={-12.4} note="Timeout provider" tone="red" />
        <StatCard label="Response Time" value={412} suffix=" ms" icon={<Clock className="h-4 w-4" />} delta={-6.1} note="Rata-rata p95" tone="cyan" />
        <StatCard label="Pending" value={42} icon={<ListChecks className="h-4 w-4" />} note="Menunggu worker" tone="amber" />
        <StatCard label="Retry Queue" value={174} icon={<RotateCcw className="h-4 w-4" />} delta={8.2} note="12 dead-letter" tone="violet" />
        <StatCard label="Username Aktif" value={106} icon={<Activity className="h-4 w-4" />} note="Round-robin" />
        <StatCard label="Sync Success Rate" value={99.2} format="percent" decimals={1} icon={<Gauge className="h-4 w-4" />} note="Target 99%" tone="green" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Inquiry per Jam" description="Sukses, gagal, dan retry" className="xl:col-span-2" action={<Badge tone="info">Hari ini</Badge>}>
          <AreaTrend data={inquiryHourly} xKey="hour" height={250} series={[{ key: "success", label: "Sukses", color: "var(--success)" }, { key: "failed", label: "Gagal", color: "var(--danger)" }, { key: "retry", label: "Retry", color: "var(--warning)" }]} />
        </SectionCard>
        <SectionCard title="Distribusi Queue" description="Snapshot worker">
          <DonutChart data={[{ name: "Success", value: 18204, color: "var(--success)" }, { name: "Pending", value: 42, color: "var(--warning)" }, { name: "Retry", value: 174, color: "var(--violet)" }]} centerValue="18.420" centerLabel="Inquiry" height={225} />
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Performa per Username" description="Top 8 biller berdasarkan request" className="xl:col-span-2">
          <div className="overflow-hidden rounded-xl border border-[color:var(--border)]">
            <table className="w-full text-left">
              <thead className="bg-[var(--surface-soft)] text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">
                <tr><th className="px-3 py-2">Username</th><th className="px-3 py-2">Request</th><th className="px-3 py-2">Success</th><th className="px-3 py-2">Failed</th><th className="px-3 py-2">Response</th><th className="px-3 py-2">Status</th></tr>
              </thead>
              <tbody>
                {billers.slice(0, 8).map((biller, index) => (
                  <tr key={biller.id} className="border-t border-[color:var(--border-soft)] text-[10px] text-[color:var(--text-soft)]">
                    <td className="px-3 py-2 font-mono">{biller.username}</td>
                    <td className="px-3 py-2 font-semibold">{formatNumber(220 + index * 37)}</td>
                    <td className="px-3 py-2 text-[color:var(--success-strong)]">{formatNumber(218 + index * 36)}</td>
                    <td className="px-3 py-2 text-[color:var(--danger-strong)]">{2 + index % 4}</td>
                    <td className="px-3 py-2">{280 + index * 23} ms</td>
                    <td className="px-3 py-2"><Badge tone={index === 6 ? "warning" : "success"}>{index === 6 ? "DEGRADED" : "ONLINE"}</Badge></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </SectionCard>

        <div className="space-y-4">
          <SectionCard title="Kontrol Sinkronisasi" description="Konfigurasi demo">
            <div className="space-y-3">
              {[
                ["Rate limiting", rateLimit, setRateLimit, "Maksimal 8 request/detik"],
                ["Circuit breaker", circuitBreaker, setCircuitBreaker, "Berhenti saat error > 10%"],
              ].map(([label, checked, setter, detail]) => (
                <div key={String(label)} className="flex items-center justify-between gap-2">
                  <div>
                    <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{String(label)}</p>
                    <p className="text-[9px] text-[color:var(--muted-2)]">{String(detail)}</p>
                  </div>
                  <Switch checked={Boolean(checked)} onCheckedChange={(value) => { (setter as (value: boolean) => void)(value); toast({ title: `${String(label)} ${value ? "aktif" : "nonaktif"}`, description: "Konfigurasi demo tidak memengaruhi worker produksi.", tone: "info" }); }} />
                </div>
              ))}
              <div className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-2.5 py-2 text-[9px] leading-4 text-[color:var(--muted)]">
                Sequential round-robin · concurrency 4 · timeout 30 dtk · exponential backoff 2^n.
              </div>
            </div>
          </SectionCard>

          <SectionCard title="Manual Inquiry" description="Simulasi request satu IDPEL">
            <div className="space-y-2">
              <Input value={manualId} onChange={(event) => setManualId(event.target.value)} placeholder="Masukkan IDPEL 11 digit" inputMode="numeric" className="h-9 text-xs" />
              <Button size="sm" className="w-full" disabled={manualId.length < 11} onClick={() => { toast({ title: "Manual inquiry disimulasikan", description: `IDPEL ${manualId} dimasukkan ke queue demo. Tidak ada request keluar.`, tone: "success" }); setManualId(""); }}>
                <Send className="h-3.5 w-3.5" /> Kirim inquiry demo
              </Button>
            </div>
          </SectionCard>
        </div>
      </div>

      <SectionCard className="mt-4" title="Riwayat Job Sinkronisasi" description="30 job terakhir · simulasi" noPadding contentClassName="p-4">
        <DataTable data={syncJobs} columns={columns} searchPlaceholder="Cari job, username, tipe..." pageSize={8} />
      </SectionCard>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Error Inspection" description="3 error terbaru" className="xl:col-span-2">
          <div className="space-y-2">
            {[
              { code: "PITU_TIMEOUT", message: "Request timeout after 30000ms", user: "ahmad.01", time: "14:22" },
              { code: "RATE_LIMITED", message: "Provider returned HTTP 429", user: "budi.02", time: "14:18" },
              { code: "INVALID_IDPEL", message: "IDPEL not found in provider response", user: "citra.03", time: "14:11" },
            ].map((error) => (
              <div key={error.code} className="flex items-start gap-2 rounded-lg border border-[color:var(--danger-border)] bg-[var(--danger-soft)] px-3 py-2">
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[color:var(--danger)]" />
                <div className="min-w-0 flex-1">
                  <p className="text-[10px] font-semibold text-[color:var(--danger-strong)]">{error.code} · {error.user}</p>
                  <p className="text-[9px] text-[color:var(--muted-2)]">{error.message}</p>
                </div>
                <span className="text-[9px] text-[color:var(--muted-3)]">{error.time}</span>
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Provider Health" description="Pitucode API">
          <div className="space-y-2">
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Status</span><StatusBadge status="ONLINE" /></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Last success</span><span className="text-[10px] font-semibold text-[color:var(--text-soft)]">2 menit lalu</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Error rate</span><span className="text-[10px] font-semibold text-[color:var(--danger-strong)]">0,8%</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">p95 latency</span><span className="text-[10px] font-semibold text-[color:var(--warning-strong)]">820 ms</span></div>
            <DemoButton variant="secondary" size="sm" className="mt-1 w-full" message="Pemeriksaan koneksi provider disimulasikan; tidak ada request keluar." title="Pemeriksaan koneksi"><Settings2 className="h-3.5 w-3.5" /> Periksa koneksi</DemoButton>
          </div>
        </SectionCard>
      </div>
    </div>
  );
}
