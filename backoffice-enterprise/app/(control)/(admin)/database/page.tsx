"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import {
  Activity,
  AlertTriangle,
  ArrowUpRight,
  Database,
  Download,
  Gauge,
  HardDrive,
  SearchCheck,
  ShieldCheck,
  Table2,
  Timer,
  Wrench,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { AreaTrend, BarTrend, DonutChart, LineTrend } from "@/components/charts";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { ConfirmAction } from "@/components/confirm-action";
import { DemoButton } from "@/components/demo-button";
import { dbTables, slowQueries } from "@/lib/demo-data";
import { formatDate, formatNumber } from "@/lib/format";
import type { DbTable, SlowQuery } from "@/lib/types";

const growth = [
  { month: "Jul", size: 3.6, tables: 8.1 },
  { month: "Agu", size: 3.9, tables: 8.4 },
  { month: "Sep", size: 4.1, tables: 8.7 },
  { month: "Okt", size: 4.4, tables: 9.0 },
  { month: "Nov", size: 4.6, tables: 9.3 },
  { month: "Des", size: 4.8, tables: 9.6 },
];

const connections = Array.from({ length: 12 }, (_, index) => ({ time: `${String(8 + index).padStart(2, "0")}:00`, active: 24 + ((index * 11) % 18), pool: 42 }));
const queryPerf = [
  { bucket: "< 50ms", value: 72 },
  { bucket: "50-100", value: 18 },
  { bucket: "100-250", value: 7 },
  { bucket: "> 250", value: 3 },
];

export default function DatabasePage() {
  const tableColumns: ColumnDef<DbTable, any>[] = [
    { accessorKey: "name", header: "Tabel", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</span> },
    { accessorKey: "rows", header: "Rows", cell: ({ row }) => formatNumber(row.original.rows) },
    { accessorKey: "sizeMb", header: "Size", cell: ({ row }) => `${formatNumber(row.original.sizeMb)} MB` },
    { accessorKey: "indexes", header: "Index", cell: ({ row }) => `${row.original.indexes} index` },
    { accessorKey: "bloat", header: "Bloat", cell: ({ row }) => <Badge tone={row.original.bloat > 6 ? "danger" : row.original.bloat > 4 ? "warning" : "success"}>{row.original.bloat}%</Badge> },
    { accessorKey: "lastVacuum", header: "Last vacuum", cell: ({ row }) => <span className="text-[10px]">{formatDate(row.original.lastVacuum)}</span> },
  ];

  const queryColumns: ColumnDef<SlowQuery, any>[] = [
    { accessorKey: "query", header: "Query", cell: ({ row }) => <span className="block max-w-[360px] truncate font-mono text-[9px] text-[color:var(--text-soft)]">{row.original.query}</span> },
    { accessorKey: "table", header: "Tabel", cell: ({ row }) => <Badge tone="neutral">{row.original.table}</Badge> },
    { accessorKey: "calls", header: "Calls", cell: ({ row }) => formatNumber(row.original.calls) },
    { accessorKey: "meanMs", header: "Mean", cell: ({ row }) => <span className="font-semibold text-[color:var(--warning-strong)]">{row.original.meanMs} ms</span> },
    { accessorKey: "totalMs", header: "Total", cell: ({ row }) => `${(row.original.totalMs / 1000).toFixed(0)} s` },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="DATA & INTEGRATION · POSTGRESQL"
        title="Database Management"
        description="Kesehatan PostgreSQL, ukuran tabel, koneksi, cache hit, slow query, dan audit integritas. Tidak ada DDL atau perubahan data dari prototype."
        icon={<Database className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success)]" /> Healthy</Badge>
            <ConfirmAction label="Audit integritas" title="Jalankan audit integritas" description="Audit read-only akan memeriksa billing yatim, duplikasi IDPEL, periode tidak valid, dan retry DEAD." message="Audit integritas demo selesai: 5 temuan, tidak ada perubahan data." confirmLabel="Jalankan audit" icon={<SearchCheck className="h-3.5 w-3.5" />} />
            <ConfirmAction label="Preview optimasi" title="Preview optimasi database" description="Preview index dan vacuum akan ditampilkan sebelum persetujuan. Tidak ada ALTER, DROP, atau DELETE massal." message="Preview optimasi demo disiapkan. Tidak ada query yang dieksekusi ke database." confirmLabel="Buka preview" variant="default" icon={<Wrench className="h-3.5 w-3.5" />} />
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Database Size" value={4.8} format="decimal" decimals={1} suffix=" GB" icon={<Database className="h-4 w-4" />} delta={2.2} note="PostgreSQL 17" />
        <StatCard label="Active Connections" value={42} icon={<Activity className="h-4 w-4" />} note="Pool 42 / 100" tone="cyan" />
        <StatCard label="Cache Hit Ratio" value={99.2} format="percent" decimals={1} icon={<Gauge className="h-4 w-4" />} delta={0.2} note="Shared buffers" tone="green" />
        <StatCard label="Slow Queries" value={slowQueries.length} icon={<Timer className="h-4 w-4" />} delta={-25} note="p95 > 100 ms" tone="amber" />
        <StatCard label="Total Rows" value={dbTables.reduce((sum, table) => sum + table.rows, 0)} icon={<Table2 className="h-4 w-4" />} note="10 tabel prioritas" tone="violet" />
        <StatCard label="Backup Status" value={1.8} format="decimal" decimals={1} suffix=" jam" icon={<ShieldCheck className="h-4 w-4" />} note="Snapshot terakhir" tone="green" />
        <StatCard label="Storage Usage" value={71} suffix="%" icon={<HardDrive className="h-4 w-4" />} note="4,8 GB / 120 GB NVMe" tone="amber" />
        <StatCard label="Transactions" value={1284000} icon={<RefreshIcon />} note="Hari ini · demo" tone="blue" />
      </div>

      <SectionCard className="mt-4" title="Database Telemetry" description="Snapshot demo PostgreSQL" noPadding contentClassName="p-4">
        <Tabs defaultValue="overview">
          <TabsList>
            <TabsTrigger value="overview"><Gauge className="h-3.5 w-3.5" /> Overview</TabsTrigger>
            <TabsTrigger value="tables"><Table2 className="h-3.5 w-3.5" /> Tables</TabsTrigger>
            <TabsTrigger value="queries"><Timer className="h-3.5 w-3.5" /> Queries</TabsTrigger>
          </TabsList>

          <TabsContent value="overview">
            <div className="grid gap-4 xl:grid-cols-3">
              <div className="xl:col-span-2">
                <p className="mb-2 text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Pertumbuhan database (GB)</p>
                <AreaTrend data={growth} xKey="month" height={240} series={[{ key: "size", label: "Database size", color: "var(--primary)" }, { key: "tables", label: "Table size", color: "var(--cyan)" }]} />
              </div>
              <div>
                <p className="mb-2 text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Storage composition</p>
                <DonutChart data={[{ name: "Tables", value: 68, color: "var(--primary)" }, { name: "Indexes", value: 21, color: "var(--cyan)" }, { name: "Other", value: 11, color: "var(--border-strong)" }]} centerValue="71%" centerLabel="Terpakai" height={230} />
              </div>
            </div>
            <div className="mt-4 grid gap-4 lg:grid-cols-2">
              <div>
                <p className="mb-2 text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Koneksi aktif vs pool</p>
                <LineTrend data={connections} xKey="time" height={200} series={[{ key: "active", label: "Active", color: "var(--primary)" }, { key: "pool", label: "Pool", color: "var(--border-strong)" }]} />
              </div>
              <div>
                <p className="mb-2 text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Distribusi query</p>
                <BarTrend data={queryPerf} xKey="bucket" height={200} series={[{ key: "value", label: "Persen", color: "var(--primary)" }]} />
              </div>
            </div>
            <div className="mt-3 grid gap-2 sm:grid-cols-3">
              {[
                ["Cache hit", "99,2%", "green"],
                ["Index hit", "97,8%", "green"],
                ["Deadlock", "0", "green"],
              ].map(([label, value, tone]) => (
                <div key={label} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                  <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">{label}</p>
                  <p className={`mt-0.5 text-sm font-semibold ${tone === "green" ? "text-[color:var(--success-strong)]" : "text-[color:var(--text-soft)]"}`}>{value}</p>
                </div>
              ))}
            </div>
          </TabsContent>

          <TabsContent value="tables">
            <DataTable data={dbTables} columns={tableColumns} searchPlaceholder="Cari nama tabel..." pageSize={10} hideSearch={false} />
            <div className="mt-3 rounded-xl border border-[color:var(--border)] bg-[var(--surface-soft)] p-3">
              <p className="text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Index analysis</p>
              <div className="mt-2 space-y-2">
                {[
                  ["billings_period_status_idx", "Sehat", 98],
                  ["customers_ulp_name_idx", "Perlu reindex", 72],
                  ["pitu_retry_queue_attempt_idx", "Bloat 8,1%", 61],
                ].map(([name, status, score]) => (
                  <div key={String(name)} className="flex items-center gap-3">
                    <span className="w-[190px] shrink-0 truncate font-mono text-[9px] text-[color:var(--text-soft)]">{name}</span>
                    <Progress value={Number(score)} tone={Number(score) > 90 ? "green" : "amber"} className="h-1.5 flex-1" />
                    <span className="w-24 text-right text-[9px] font-semibold text-[color:var(--muted)]">{status}</span>
                  </div>
                ))}
              </div>
            </div>
          </TabsContent>

          <TabsContent value="queries">
            <DataTable data={slowQueries} columns={queryColumns} searchPlaceholder="Cari query atau tabel..." pageSize={4} hideSearch />
            <div className="mt-3 grid gap-2 sm:grid-cols-2">
              <div className="rounded-xl border border-[color:var(--warning-border)] bg-[var(--warning-soft)] p-3">
                <p className="flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wide text-[color:var(--warning-strong)]"><AlertTriangle className="h-3.5 w-3.5" /> Anomali terdeteksi</p>
                <ul className="mt-1.5 space-y-1 text-[10px] leading-4 text-[color:var(--muted)]">
                  <li>• 3 query &gt; 150 ms pada periode aktif.</li>
                  <li>• Bloat 8,1% pada tabel retry queue.</li>
                  <li>• 12 retry DEAD memerlukan review.</li>
                </ul>
              </div>
              <div className="rounded-xl border border-[color:var(--success-border)] bg-[var(--success-soft)] p-3">
                <p className="flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wide text-[color:var(--success-strong)]"><ShieldCheck className="h-3.5 w-3.5" /> Guardrail aktif</p>
                <ul className="mt-1.5 space-y-1 text-[10px] leading-4 text-[color:var(--muted)]">
                  <li>• Tidak ada DROP/TRUNCATE/ALTER otomatis.</li>
                  <li>• Optimasi harus preview + approval + audit.</li>
                  <li>• Prototype tidak terhubung database produksi.</li>
                </ul>
              </div>
            </div>
          </TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Integritas Data" description="Temuan audit read-only" className="xl:col-span-2">
          <div className="space-y-2">
            {[
              { title: "Billing yatim", detail: "3 baris billings tanpa customer valid", severity: "WARNING", count: 3 },
              { title: "IDPEL duplikat", detail: "1 pasang IDPEL pada customers", severity: "CRITICAL", count: 1 },
              { title: "Retry DEAD", detail: "12 job memerlukan review manual", severity: "WARNING", count: 12 },
              { title: "Staging tertunda", detail: "28 baris billing_master_staging belum diproses", severity: "INFO", count: 28 },
            ].map((finding) => (
              <div key={finding.title} className="flex items-center gap-3 rounded-xl border border-[color:var(--border-soft)] bg-white/60 px-3 py-2.5">
                <span className={`flex h-7 w-7 items-center justify-center rounded-lg ${finding.severity === "CRITICAL" ? "bg-[var(--danger-soft)] text-[color:var(--danger-strong)]" : finding.severity === "WARNING" ? "bg-[var(--warning-soft)] text-[color:var(--warning-strong)]" : "bg-[var(--primary-soft)] text-[color:var(--primary-strong)]"}`}><AlertTriangle className="h-3.5 w-3.5" /></span>
                <div className="min-w-0 flex-1">
                  <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{finding.title}</p>
                  <p className="text-[9px] text-[color:var(--muted-2)]">{finding.detail}</p>
                </div>
                <Badge tone={finding.severity === "CRITICAL" ? "danger" : finding.severity === "WARNING" ? "warning" : "info"}>{finding.count}</Badge>
                <StatusBadge status={finding.severity} />
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Backup & Maintenance" description="Status demo">
          <div className="space-y-2">
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Last backup</span><span className="text-[10px] font-semibold text-[color:var(--text-soft)]">1,8 jam lalu</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Retention</span><span className="text-[10px] font-semibold text-[color:var(--text-soft)]">7 hari</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Last vacuum</span><span className="text-[10px] font-semibold text-[color:var(--text-soft)]">5,3 jam lalu</span></div>
            <DemoButton variant="secondary" size="sm" className="w-full" message="Backup on-demand disimulasikan; tidak ada snapshot produksi yang dibuat." title="Backup demo"><ShieldCheck className="h-3.5 w-3.5" /> Backup sekarang</DemoButton>
            <DemoButton variant="ghost" size="sm" className="w-full" message="Export statistik database demo disiapkan sebagai CSV." title="Export statistik"><Download className="h-3.5 w-3.5" /> Export statistik</DemoButton>
          </div>
        </SectionCard>
      </div>
    </div>
  );
}

function RefreshIcon() {
  return <Activity className="h-4 w-4" />;
}
