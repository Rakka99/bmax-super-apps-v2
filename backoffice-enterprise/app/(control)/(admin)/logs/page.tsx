"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { AlertTriangle, CheckCircle2, Download, Eye, ScrollText, ShieldAlert, Terminal } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { incidents, logs } from "@/lib/demo-data";
import { formatDateTime, formatTime } from "@/lib/format";
import type { Incident, LogEntry } from "@/lib/types";

export default function LogsPage() {
  const [level, setLevel] = React.useState("SEMUA");
  const [selectedLog, setSelectedLog] = React.useState<LogEntry | null>(null);
  const filtered = level === "SEMUA" ? logs : logs.filter((log) => log.level === level);

  const logColumns: ColumnDef<LogEntry, any>[] = [
    { accessorKey: "timestamp", header: "Waktu", cell: ({ row }) => <span className="whitespace-nowrap text-[10px] text-[color:var(--muted)]">{formatDateTime(row.original.timestamp)}</span> },
    { accessorKey: "level", header: "Level", cell: ({ row }) => <StatusBadge status={row.original.level === "ERROR" ? "FAILED" : row.original.level === "WARN" ? "WARNING" : row.original.level === "DEBUG" ? "INFO" : "SUCCESS"} /> },
    { accessorKey: "service", header: "Service", cell: ({ row }) => <Badge tone="neutral">{row.original.service}</Badge> },
    { accessorKey: "message", header: "Message", cell: ({ row }) => <span className="block max-w-[360px] truncate text-[10px] text-[color:var(--text-soft)]">{row.original.message}</span> },
    { accessorKey: "trace", header: "Trace", cell: ({ row }) => <span className="font-mono text-[9px] text-[color:var(--muted-2)]">{row.original.trace}</span> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelectedLog(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  const incidentColumns: ColumnDef<Incident, any>[] = [
    { accessorKey: "code", header: "Kode", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.code}</span> },
    { accessorKey: "title", header: "Insiden", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.title}</span> },
    { accessorKey: "severity", header: "Severity", cell: ({ row }) => <StatusBadge status={row.original.severity} /> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "requester", header: "Pemohon" },
    { accessorKey: "createdAt", header: "Dibuat", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.createdAt)}</span> },
    { accessorKey: "result", header: "Hasil", cell: ({ row }) => <span className="block max-w-[220px] truncate text-[10px] text-[color:var(--muted)]">{row.original.result}</span> },
  ];

  const workerLogs = logs.filter((log) => log.service.includes("worker"));
  const dbLogs = logs.filter((log) => ["postgres", "redis"].includes(log.service));

  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · LOGS"
        title="System Logs"
        description="Log sistem, riwayat insiden, worker, dan database. Filter level dan trace untuk investigasi cepat."
        icon={<ScrollText className="h-5 w-5" />}
        actions={
          <>
            <Select value={level} onChange={(event) => setLevel(event.target.value)} className="h-9 w-[130px] text-xs">
              <option value="SEMUA">Semua level</option>
              <option value="INFO">Info</option>
              <option value="WARN">Warning</option>
              <option value="ERROR">Error</option>
              <option value="DEBUG">Debug</option>
            </Select>
            <DemoButton variant="secondary" size="sm" message="Export log demo disiapkan sebagai file teks simulasi." title="Export logs"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Event" value={logs.length} icon={<ScrollText className="h-4 w-4" />} note="Snapshot demo" />
        <StatCard label="Error" value={logs.filter((log) => log.level === "ERROR").length} icon={<AlertTriangle className="h-4 w-4" />} note="Perlu investigasi" tone="red" />
        <StatCard label="Warning" value={logs.filter((log) => log.level === "WARN").length} icon={<ShieldAlert className="h-4 w-4" />} note="Pantau tren" tone="amber" />
        <StatCard label="Insiden Terbuka" value={incidents.filter((incident) => incident.status !== "RESOLVED").length} icon={<CheckCircle2 className="h-4 w-4" />} note="Dari 12 insiden" tone="violet" />
      </div>

      <SectionCard className="mt-4" title="Log Explorer" description="System events, insiden, worker, dan database" noPadding contentClassName="p-4">
        <Tabs defaultValue="system">
          <TabsList>
            <TabsTrigger value="system"><Terminal className="h-3.5 w-3.5" /> System Events</TabsTrigger>
            <TabsTrigger value="incidents"><AlertTriangle className="h-3.5 w-3.5" /> Riwayat Insiden</TabsTrigger>
            <TabsTrigger value="worker"><ActivityIcon /> Worker Logs</TabsTrigger>
            <TabsTrigger value="database"><DatabaseIcon /> Database Logs</TabsTrigger>
          </TabsList>
          <TabsContent value="system"><DataTable data={filtered} columns={logColumns} searchPlaceholder="Cari pesan, service, trace..." pageSize={10} /></TabsContent>
          <TabsContent value="incidents"><DataTable data={incidents} columns={incidentColumns} searchPlaceholder="Cari kode, insiden, pemohon..." pageSize={8} /></TabsContent>
          <TabsContent value="worker"><DataTable data={workerLogs} columns={logColumns} searchPlaceholder="Cari worker log..." pageSize={8} /></TabsContent>
          <TabsContent value="database"><DataTable data={dbLogs} columns={logColumns} searchPlaceholder="Cari database log..." pageSize={8} /></TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Error Terbaru" description="3 error kritis" className="xl:col-span-2">
          <div className="space-y-2">
            {logs.filter((log) => log.level === "ERROR").slice(0, 3).map((log) => (
              <div key={log.id} className="flex items-start gap-2 rounded-lg border border-[color:var(--danger-border)] bg-[var(--danger-soft)] px-3 py-2">
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[color:var(--danger)]" />
                <div className="min-w-0 flex-1"><p className="truncate text-[10px] font-semibold text-[color:var(--danger-strong)]">{log.message}</p><p className="text-[9px] text-[color:var(--muted-2)]">{log.service} · {log.trace}</p></div>
                <span className="text-[9px] text-[color:var(--muted-3)]">{formatTime(log.timestamp)}</span>
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Log Retention" description="Kebijakan demo">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• System events: 14 hari.</li>
            <li>• Worker logs: 7 hari.</li>
            <li>• Database logs: 7 hari.</li>
            <li>• Audit trail: 90 hari.</li>
            <li>• Prototype tidak menyimpan log nyata.</li>
          </ul>
        </SectionCard>
      </div>

      <Dialog open={Boolean(selectedLog)} onOpenChange={(open) => { if (!open) setSelectedLog(null); }}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="info" className="w-fit"><Terminal className="h-3 w-3" /> Log detail</Badge>
            <DialogTitle>{selectedLog?.service}</DialogTitle>
            <DialogDescription>{selectedLog ? formatDateTime(selectedLog.timestamp) : ""} · {selectedLog?.trace}</DialogDescription>
          </DialogHeader>
          <div className="space-y-3 px-5 py-4">
            <div className="rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2 text-[11px] leading-5 text-[color:var(--text-soft)]">{selectedLog?.message}</div>
            <div className="grid grid-cols-2 gap-2">
              <div className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Level</p><p className="text-[11px] font-semibold">{selectedLog?.level}</p></div>
              <div className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Service</p><p className="text-[11px] font-semibold">{selectedLog?.service}</p></div>
            </div>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}

function ActivityIcon() {
  return <Terminal className="h-3.5 w-3.5" />;
}

function DatabaseIcon() {
  return <ScrollText className="h-3.5 w-3.5" />;
}
