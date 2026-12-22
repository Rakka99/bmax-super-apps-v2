"use client";

import * as React from "react";
import {
  Activity,
  AlertTriangle,
  Boxes,
  Cpu,
  Database,
  HardDrive,
  MemoryStick,
  Network,
  RefreshCw,
  Server,
  ShieldCheck,
  Timer,
  Zap,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { AreaTrend, LineTrend, LiveMetricChart } from "@/components/charts";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { ConfirmAction } from "@/components/confirm-action";
import { DemoButton } from "@/components/demo-button";
import { containers, logs, summary, workers } from "@/lib/demo-data";
import { formatNumber } from "@/lib/format";

const network = Array.from({ length: 16 }, (_, index) => ({
  time: `${String(8 + Math.floor(index / 2)).padStart(2, "0")}:${index % 2 === 0 ? "00" : "30"}`,
  inbound: 120 + (index * 37) % 260,
  outbound: 80 + (index * 23) % 180,
}));

export default function VpsPage() {
  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · VPS"
        title="VPS Monitoring"
        description="Host 8 core / 16 GB RAM / 120 GB NVMe. CPU, RAM, disk, network, container, service, dan event operasional dalam satu panel."
        icon={<Server className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><span className="pulse-dot status-dot text-[color:var(--success)]" /> Online · 18d 4h</Badge>
            <ConfirmAction label="Restart service" title="Restart service terpilih" description="Restart service memerlukan validasi izin, konfirmasi, dan audit. Aksi pada prototype hanya simulasi." message="Restart service demo dicatat pada audit; tidak ada service produksi yang direstart." confirmLabel="Restart simulasi" variant="danger" tone="danger" icon={<RefreshCw className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="CPU Usage" value={summary.vps.cpu} suffix="%" icon={<Cpu className="h-4 w-4" />} delta={-3.2} note="8 core · load 1,84" tone="blue" />
        <StatCard label="RAM Usage" value={summary.vps.ram} suffix="%" icon={<MemoryStick className="h-4 w-4" />} delta={1.4} note="10,1 GB / 16 GB" tone="violet" />
        <StatCard label="Disk Usage" value={summary.vps.disk} suffix="%" icon={<HardDrive className="h-4 w-4" />} delta={0.6} note="85,2 GB / 120 GB" tone="amber" />
        <StatCard label="Network Out" value={212} suffix=" Mbps" icon={<Network className="h-4 w-4" />} delta={6.8} note="p95 340 Mbps" tone="cyan" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="CPU Real-time" description="Animated demo · 2 detik" className="xl:col-span-2">
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <div className="mb-1 flex justify-between text-[10px] font-semibold"><span className="text-[color:var(--muted)]">CPU</span><span className="text-[color:var(--primary)]">42%</span></div>
              <LiveMetricChart label="CPU" color="var(--primary)" initial={42} variance={9} height={168} />
            </div>
            <div>
              <div className="mb-1 flex justify-between text-[10px] font-semibold"><span className="text-[color:var(--muted)]">RAM</span><span className="text-[color:var(--violet)]">63%</span></div>
              <LiveMetricChart label="RAM" color="var(--violet)" initial={63} variance={4} height={168} />
            </div>
          </div>
        </SectionCard>

        <SectionCard title="Server Health" description="Snapshot host">
          <div className="space-y-3">
            {[
              { label: "CPU", value: 42, tone: "blue" as const },
              { label: "RAM", value: 63, tone: "violet" as const },
              { label: "Disk", value: 71, tone: "amber" as const },
            ].map((item) => (
              <div key={item.label}>
                <div className="mb-1 flex justify-between text-[10px]"><span className="font-semibold text-[color:var(--text-soft)]">{item.label}</span><span className="text-[color:var(--muted-2)]">{item.value}%</span></div>
                <Progress value={item.value} tone={item.tone} />
              </div>
            ))}
            <div className="grid grid-cols-2 gap-2 pt-1">
              <div className="rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Load average</p><p className="text-sm font-semibold text-[color:var(--text-soft)]">1,84</p></div>
              <div className="rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Uptime</p><p className="text-sm font-semibold text-[color:var(--text-soft)]">18d 4h</p></div>
            </div>
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Network Traffic" description="Inbound / outbound demo" className="xl:col-span-2">
          <AreaTrend data={network} xKey="time" height={240} series={[{ key: "inbound", label: "Inbound", color: "var(--cyan)" }, { key: "outbound", label: "Outbound", color: "var(--primary)" }]} />
        </SectionCard>
        <SectionCard title="Service Status" description="6 layanan inti">
          <div className="space-y-2">
            {[
              ["PostgreSQL", "HEALTHY", "42 koneksi", Database],
              ["Redis", "RUNNING", "224 MB", Zap],
              ["Docker", "WARNING", "1 restart", Boxes],
              ["Worker Inquiry", "RUNNING", "42 queue", Activity],
              ["Supabase", "HEALTHY", "12 ms", ShieldCheck],
              ["API Pitucode", "ONLINE", "412 ms", Network],
            ].map(([name, status, detail, Icon]) => (
              <div key={String(name)} className="flex items-center gap-2.5 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[color:var(--primary)]"><Icon className="h-3.5 w-3.5" /></span>
                <div className="min-w-0 flex-1"><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{String(name)}</p><p className="text-[9px] text-[color:var(--muted-2)]">{String(detail)}</p></div>
                <StatusBadge status={String(status)} />
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Container Resource Usage" description="Docker snapshot" className="xl:col-span-2">
          <div className="overflow-hidden rounded-xl border border-[color:var(--border)]">
            <table className="w-full text-left">
              <thead className="bg-[var(--surface-soft)] text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]"><tr><th className="px-3 py-2">Container</th><th className="px-3 py-2">Status</th><th className="px-3 py-2">CPU</th><th className="px-3 py-2">Memory</th><th className="px-3 py-2">Restart</th></tr></thead>
              <tbody>
                {containers.map((container) => (
                  <tr key={container.id} className="border-t border-[color:var(--border-soft)] text-[10px] text-[color:var(--text-soft)]">
                    <td className="px-3 py-2 font-mono">{container.name}</td>
                    <td className="px-3 py-2"><StatusBadge status={container.status} /></td>
                    <td className="px-3 py-2">{container.cpu}%</td>
                    <td className="px-3 py-2">{formatNumber(container.memoryMb)} MB</td>
                    <td className={`px-3 py-2 font-semibold ${container.restarts > 3 ? "text-[color:var(--danger-strong)]" : ""}`}>{container.restarts}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </SectionCard>
        <SectionCard title="Resource Alerts" description="Butuh perhatian">
          <div className="space-y-2">
            {[
              ["CPU tinggi", "86% selama 5 menit", "WARNING"],
              ["cloudflared restart", "7 restart / 12 menit", "CRITICAL"],
              ["Disk 71%", "Pantau pertumbuhan", "INFO"],
            ].map(([title, detail, status]) => (
              <div key={title} className="flex items-start gap-2 rounded-lg border border-[color:var(--warning-border)] bg-[var(--warning-soft)] px-2.5 py-2">
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[color:var(--warning-strong)]" />
                <div className="min-w-0 flex-1"><p className="text-[10px] font-semibold text-[color:var(--warning-strong)]">{title}</p><p className="text-[9px] text-[color:var(--warning-strong)]">{detail}</p></div>
                <StatusBadge status={status} />
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <SectionCard title="System Events" description="6 event terakhir">
          <div className="space-y-1.5">
            {logs.filter((log) => log.level !== "DEBUG").slice(0, 6).map((log) => (
              <div key={log.id} className="flex items-start gap-2 rounded-lg px-2 py-1.5 hover:bg-[var(--surface-soft)]">
                <StatusBadge status={log.level === "ERROR" ? "FAILED" : log.level === "WARN" ? "WARNING" : "SUCCESS"} />
                <div className="min-w-0 flex-1"><p className="truncate text-[10px] text-[color:var(--text-soft)]">{log.message}</p><p className="text-[9px] text-[color:var(--muted-2)]">{log.service} · {log.trace}</p></div>
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Worker Summary" description="4 worker">
          <div className="space-y-2">
            {workers.map((worker) => (
              <div key={worker.id} className="flex items-center gap-2 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[color:var(--primary)]"><Cpu className="h-3.5 w-3.5" /></span>
                <div className="min-w-0 flex-1"><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{worker.name}</p><p className="text-[9px] text-[color:var(--muted-2)]">{worker.processed} diproses · {worker.queue} queue</p></div>
                <StatusBadge status={worker.status} />
              </div>
            ))}
          </div>
          <DemoButton size="sm" variant="secondary" className="mt-3 w-full" message="Pemeriksaan host demo disimulasikan; tidak ada perintah shell yang dijalankan." title="Pemeriksaan host"><Timer className="h-3.5 w-3.5" /> Cek host</DemoButton>
        </SectionCard>
      </div>
    </div>
  );
}
