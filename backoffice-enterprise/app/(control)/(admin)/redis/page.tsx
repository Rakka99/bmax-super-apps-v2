"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Activity, Database, Gauge, HardDrive, KeyRound, MemoryStick, Zap } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { AreaTrend, DonutChart } from "@/components/charts";
import { Badge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { DemoButton } from "@/components/demo-button";
import { formatNumber } from "@/lib/format";

const memoryTrend = Array.from({ length: 14 }, (_, index) => ({ time: `${String(7 + index).padStart(2, "0")}:00`, used: 160 + ((index * 13) % 70), peak: 210 + ((index * 7) % 50) }));
const keyspaces = [
  { name: "inquiry:*", keys: 12840, ttl: "15 mnt", memory: "48 MB", hitRate: 99.4 },
  { name: "customer:*", keys: 9240, ttl: "1 jam", memory: "62 MB", hitRate: 98.8 },
  { name: "billing:*", keys: 7120, ttl: "30 mnt", memory: "54 MB", hitRate: 99.1 },
  { name: "session:*", keys: 218, ttl: "8 jam", memory: "4 MB", hitRate: 97.2 },
  { name: "queue:*", keys: 174, ttl: "—", memory: "2 MB", hitRate: 95.8 },
];

export default function RedisPage() {
  const columns: ColumnDef<(typeof keyspaces)[number], any>[] = [
    { accessorKey: "name", header: "Keyspace", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</span> },
    { accessorKey: "keys", header: "Keys", cell: ({ row }) => formatNumber(row.original.keys) },
    { accessorKey: "memory", header: "Memory" },
    { accessorKey: "ttl", header: "TTL" },
    { accessorKey: "hitRate", header: "Hit rate", cell: ({ row }) => <Badge tone="success">{row.original.hitRate}%</Badge> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="INFRASTRUCTURE · REDIS"
        title="Redis Monitoring"
        description="Memory, hit rate, keyspace, command stats, dan latensi Redis. Tidak ada flush atau perubahan data cache dari prototype."
        icon={<Zap className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><span className="pulse-dot status-dot text-[color:var(--success)]" /> Running</Badge>
            <DemoButton size="sm" variant="secondary" message="PING dan diagnostik Redis disimulasikan; tidak ada koneksi ke instance produksi." title="Diagnostik Redis"><Activity className="h-3.5 w-3.5" /> Diagnostik</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Memory Used" value={224} suffix=" MB" icon={<MemoryStick className="h-4 w-4" />} delta={2.1} note="Peak 312 MB" tone="violet" />
        <StatCard label="Hit Rate" value={99.1} format="percent" decimals={1} icon={<Gauge className="h-4 w-4" />} delta={0.3} note="Cache efektif" tone="green" />
        <StatCard label="Total Keys" value={29588} icon={<KeyRound className="h-4 w-4" />} delta={1.4} note="5 keyspace" />
        <StatCard label="Ops / sec" value={1840} icon={<Zap className="h-4 w-4" />} delta={5.8} note="p95 latency 0,4 ms" tone="cyan" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Memory Usage" description="Used vs peak · demo" className="xl:col-span-2">
          <AreaTrend data={memoryTrend} xKey="time" height={245} series={[{ key: "used", label: "Used (MB)", color: "var(--violet)" }, { key: "peak", label: "Peak (MB)", color: "var(--border-strong)" }]} />
        </SectionCard>
        <SectionCard title="Hit vs Miss" description="Command GET">
          <DonutChart data={[{ name: "Hit", value: 99.1, color: "var(--success)" }, { name: "Miss", value: 0.9, color: "var(--warning)" }]} centerValue="99,1%" centerLabel="Hit rate" height={230} />
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Keyspace" description="Distribusi key dan TTL" className="xl:col-span-2" noPadding contentClassName="p-4">
          <DataTable data={keyspaces} columns={columns} searchPlaceholder="Cari keyspace..." pageSize={5} hideSearch />
        </SectionCard>
        <SectionCard title="Redis Health" description="Snapshot instance">
          <div className="space-y-2">
            {[
              ["Version", "8.2.1", "neutral"],
              ["Connected clients", "18", "neutral"],
              ["Evicted keys", "0", "success"],
              ["Expired keys", "1.284", "info"],
              ["Fragmentation", "1,18", "success"],
              ["Persistence", "RDB + AOF", "success"],
            ].map(([label, value, tone]) => (
              <div key={label} className="flex items-center justify-between rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className="text-[10px] text-[color:var(--muted)]">{label}</span>
                <Badge tone={tone as "neutral" | "success" | "info"}>{value}</Badge>
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-3 sm:grid-cols-3">
        <SectionCard title="Command Stats" description="Top commands">
          {[
            ["GET", "84.2%", 84],
            ["SET", "11.4%", 11],
            ["DEL", "3.1%", 3],
            ["EXPIRE", "1.3%", 1],
          ].map(([command, percent, value]) => (
            <div key={command} className="mb-2">
              <div className="mb-1 flex justify-between text-[10px]"><span className="font-mono font-semibold text-[color:var(--text-soft)]">{command}</span><span className="text-[color:var(--muted-2)]">{percent}</span></div>
              <Progress value={Number(value)} tone="blue" className="h-1.5" />
            </div>
          ))}
        </SectionCard>
        <SectionCard title="Cache Safety" description="Guardrail">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• Tidak ada FLUSHALL/FLUSHDB di prototype.</li>
            <li>• Cache hanya dibaca dari snapshot demo.</li>
            <li>• Aksi destruktif memerlukan approval Admin.</li>
          </ul>
        </SectionCard>
        <SectionCard title="Persistence" description="RDB + AOF">
          <div className="space-y-2">
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Last save</span><span className="text-[10px] font-semibold">2 menit lalu</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">AOF size</span><span className="text-[10px] font-semibold">38 MB</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">RDB size</span><span className="text-[10px] font-semibold">22 MB</span></div>
            <div className="flex items-center justify-between rounded-lg bg-[var(--surface-soft)] px-2.5 py-2"><span className="text-[10px] text-[color:var(--muted)]">Disk</span><span className="text-[10px] font-semibold text-[color:var(--success-strong)]">Healthy</span></div>
          </div>
        </SectionCard>
      </div>
    </div>
  );
}
