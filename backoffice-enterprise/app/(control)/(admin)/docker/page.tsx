"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Boxes, Cpu, HardDrive, MemoryStick, RefreshCw, RotateCcw, Terminal } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { BarTrend } from "@/components/charts";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/input";
import { ConfirmAction } from "@/components/confirm-action";
import { DemoButton } from "@/components/demo-button";
import { containers, logs } from "@/lib/demo-data";
import { formatNumber } from "@/lib/format";
import type { Container } from "@/lib/types";

export default function DockerPage() {
  const [selectedContainer, setSelectedContainer] = React.useState(containers[0]?.name ?? "");

  const columns: ColumnDef<Container, any>[] = [
    { accessorKey: "name", header: "Container", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</span> },
    { accessorKey: "image", header: "Image", cell: ({ row }) => <span className="block max-w-[220px] truncate text-[10px] text-[color:var(--muted)]">{row.original.image}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "cpu", header: "CPU", cell: ({ row }) => `${row.original.cpu}%` },
    { accessorKey: "memoryMb", header: "Memory", cell: ({ row }) => `${formatNumber(row.original.memoryMb)} MB` },
    { accessorKey: "restarts", header: "Restart", cell: ({ row }) => <Badge tone={row.original.restarts > 3 ? "danger" : row.original.restarts > 0 ? "warning" : "success"}>{row.original.restarts}x</Badge> },
    { accessorKey: "uptime", header: "Uptime" },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelectedContainer(row.original.name)}><Terminal className="h-3.5 w-3.5" /> Logs</Button> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · DOCKER"
        title="Docker Monitoring"
        description="Status container, resource usage, restart count, uptime, dan log. Restart pada prototype hanya simulasi dengan konfirmasi."
        icon={<Boxes className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="warning"><span className="h-1.5 w-1.5 rounded-full bg-[var(--warning)]" /> 1 restart anomaly</Badge>
            <ConfirmAction label="Restart container" title="Restart container" description="Pilih container pada tabel, lalu restart memerlukan validasi izin dan audit. Prototype tidak menjalankan docker." message="Restart container demo dicatat; tidak ada container produksi yang direstart." confirmLabel="Restart simulasi" variant="danger" tone="danger" icon={<RotateCcw className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Container Running" value={containers.filter((item) => item.status === "RUNNING").length} icon={<Boxes className="h-4 w-4" />} note={`${containers.length} total container`} tone="green" />
        <StatCard label="Total CPU" value={containers.reduce((sum, item) => sum + item.cpu, 0)} format="decimal" decimals={1} suffix="%" icon={<Cpu className="h-4 w-4" />} note="Snapshot demo" tone="blue" />
        <StatCard label="Total Memory" value={containers.reduce((sum, item) => sum + item.memoryMb, 0)} suffix=" MB" icon={<MemoryStick className="h-4 w-4" />} note="Semua container" tone="violet" />
        <StatCard label="Restart Anomaly" value={containers.reduce((sum, item) => sum + item.restarts, 0)} icon={<RefreshCw className="h-4 w-4" />} note="cloudflared 7x" tone="red" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="CPU per Container" description="Persentase snapshot" className="xl:col-span-2">
          <BarTrend
            data={containers.map((container) => ({ name: container.name.replace("bmax-", ""), cpu: container.cpu, memory: Math.round(container.memoryMb / 10) }))}
            xKey="name"
            height={250}
            series={[{ key: "cpu", label: "CPU %", color: "var(--primary)" }, { key: "memory", label: "Memory (x10 MB)", color: "var(--cyan)" }]}
          />
        </SectionCard>
        <SectionCard title="Docker Health" description="Daemon & compose">
          <div className="space-y-2">
            {[
              ["Docker daemon", "RUNNING", "27.4.1"],
              ["Compose project", "RUNNING", "bmax-prod"],
              ["Network", "HEALTHY", "bridge"],
              ["Volume", "HEALTHY", "6 volume"],
              ["Restart policy", "ON-FAILURE", "max 5"],
            ].map(([name, status, detail]) => (
              <div key={name} className="flex items-center justify-between rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{name}</p><p className="text-[9px] text-[color:var(--muted-2)]">{detail}</p></div>
                <StatusBadge status={status} />
              </div>
            ))}
          </div>
          <DemoButton size="sm" variant="secondary" className="mt-3 w-full" message="Pemeriksaan container demo disimulasikan; tidak ada docker command yang dijalankan." title="Pemeriksaan container"><ShieldIcon /> Cek container</DemoButton>
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Daftar Container" description="Docker ps snapshot" noPadding contentClassName="p-4">
        <DataTable data={containers} columns={columns} searchPlaceholder="Cari container, image..." pageSize={8} />
      </SectionCard>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Container Logs" description="Tail 20 baris · demo" className="xl:col-span-2">
          <div className="mb-2 flex items-center gap-2">
            <Select value={selectedContainer} onChange={(event) => setSelectedContainer(event.target.value)} className="h-8 w-full max-w-xs text-[10px]">
              {containers.map((container) => <option key={container.id} value={container.name}>{container.name}</option>)}
            </Select>
            <Badge tone="info">{selectedContainer}</Badge>
          </div>
          <div className="max-h-[260px] overflow-y-auto rounded-xl border border-[color:var(--navy)] bg-[var(--navy)] p-3 font-mono text-[9px] leading-5 text-[#c7d5e8] scroll-thin">
            {logs.slice(0, 14).map((log, index) => (
              <div key={log.id} className="flex gap-2">
                <span className="shrink-0 text-[#7f9bb8]">{String(index + 1).padStart(2, "0")}</span>
                <span className={log.level === "ERROR" ? "text-[#ff9b9b]" : log.level === "WARN" ? "text-[#f7c948]" : "text-[#7ee2b8]"}>{log.level.padEnd(5)}</span>
                <span className="truncate">{log.message}</span>
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Action Guardrail" description="Keamanan operasi">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• Restart container memerlukan role ADMIN.</li>
            <li>• Konfirmasi + alasan + checkbox simulasi wajib.</li>
            <li>• Audit log mencatat aktor, target, dan alasan.</li>
            <li>• Tidak ada eksekusi shell dari browser.</li>
          </ul>
          <div className="mt-3 rounded-lg border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2 text-[10px] leading-4 text-[color:var(--success-strong)]"><HardDrive className="mb-1 h-3.5 w-3.5" /> Volume dan network dalam kondisi sehat pada snapshot demo.</div>
        </SectionCard>
      </div>
    </div>
  );
}

function ShieldIcon() {
  return <Boxes className="h-3.5 w-3.5" />;
}
