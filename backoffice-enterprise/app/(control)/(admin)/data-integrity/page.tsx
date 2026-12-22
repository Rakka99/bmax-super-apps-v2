"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { AlertTriangle, CheckCircle2, Download, Eye, Play, ShieldCheck, Sparkles } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { DonutChart } from "@/components/charts";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfirmAction } from "@/components/confirm-action";
import { DemoButton } from "@/components/demo-button";
import { useToast } from "@/components/ui/toast";

type Finding = {
  id: string;
  check: string;
  entity: string;
  severity: "CRITICAL" | "WARNING" | "INFO";
  count: number;
  sample: string;
  status: "OPEN" | "REVIEW" | "RESOLVED";
};

const findings: Finding[] = [
  { id: "f1", check: "Billing yatim", entity: "billings", severity: "WARNING", count: 3, sample: "IDPEL 5211xxxxxxx tidak ditemukan", status: "OPEN" },
  { id: "f2", check: "IDPEL duplikat", entity: "customers", severity: "CRITICAL", count: 1, sample: "52110000001 muncul 2x", status: "REVIEW" },
  { id: "f3", check: "Periode tidak valid", entity: "billings", severity: "WARNING", count: 4, sample: "Periode 202613 di luar kalender", status: "OPEN" },
  { id: "f4", check: "Retry DEAD", entity: "pitu_sync_retry_queue", severity: "WARNING", count: 12, sample: "Attempt >= 5 tanpa review", status: "OPEN" },
  { id: "f5", check: "Staging tertunda", entity: "billing_master_staging", severity: "INFO", count: 28, sample: "Umur staging > 24 jam", status: "REVIEW" },
  { id: "f6", check: "Nominal negatif", entity: "billings", severity: "CRITICAL", count: 0, sample: "Tidak ada temuan", status: "RESOLVED" },
];

export default function DataIntegrityPage() {
  const toast = useToast();
  const open = findings.filter((finding) => finding.status !== "RESOLVED").reduce((sum, finding) => sum + finding.count, 0);

  const columns: ColumnDef<Finding, any>[] = [
    { accessorKey: "check", header: "Pemeriksaan", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.check}</span> },
    { accessorKey: "entity", header: "Entitas", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.entity}</span> },
    { accessorKey: "severity", header: "Severity", cell: ({ row }) => <StatusBadge status={row.original.severity} /> },
    { accessorKey: "count", header: "Temuan", cell: ({ row }) => <Badge tone={row.original.count > 0 ? "warning" : "success"}>{row.original.count}</Badge> },
    { accessorKey: "sample", header: "Sample", cell: ({ row }) => <span className="block max-w-[240px] truncate text-[10px] text-[color:var(--muted)]">{row.original.sample}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => toast({ title: "Preview temuan demo", description: `${row.original.check}: ${row.original.sample}. Perbaikan tidak dijalankan otomatis.`, tone: "info" })}><Eye className="h-3.5 w-3.5" /> Review</Button> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="DATA & INTEGRATION · INTEGRITY"
        title="Data Integrity"
        description="Audit read-only untuk billing yatim, duplikasi, periode tidak valid, retry DEAD, dan staging tertunda. Tidak ada auto-fix."
        icon={<ShieldCheck className="h-5 w-5" />}
        actions={
          <>
            <ConfirmAction label="Run audit" title="Jalankan audit integritas" description="Audit akan memeriksa 10 aturan integritas pada snapshot demo. Hasil tidak mengubah data." message="Audit demo selesai: 6 pemeriksaan, 48 temuan, 0 perubahan data." confirmLabel="Jalankan audit" icon={<Play className="h-3.5 w-3.5" />} />
            <DemoButton variant="secondary" size="sm" message="Export temuan integritas demo disiapkan sebagai CSV." title="Export temuan"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Temuan" value={findings.reduce((sum, finding) => sum + finding.count, 0)} icon={<AlertTriangle className="h-4 w-4" />} note="6 pemeriksaan" tone="amber" />
        <StatCard label="Critical" value={findings.filter((finding) => finding.severity === "CRITICAL").reduce((sum, finding) => sum + finding.count, 0)} icon={<AlertTriangle className="h-4 w-4" />} note="Perlu review segera" tone="red" />
        <StatCard label="Open" value={open} icon={<Eye className="h-4 w-4" />} note="Belum ditindaklanjuti" tone="violet" />
        <StatCard label="Resolved" value={findings.filter((finding) => finding.status === "RESOLVED").length} icon={<CheckCircle2 className="h-4 w-4" />} note="Pemeriksaan bersih" tone="green" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Severity Distribution" description="Snapshot temuan">
          <DonutChart data={[{ name: "Critical", value: 1, color: "var(--danger)" }, { name: "Warning", value: 19, color: "var(--warning)" }, { name: "Info", value: 28, color: "var(--primary)" }]} centerValue="48" centerLabel="Temuan" height={230} />
        </SectionCard>
        <SectionCard title="Pemeriksaan Terakhir" description="Guardrail aktif" className="xl:col-span-2">
          <div className="grid gap-2 sm:grid-cols-2">
            {[
              ["Billing yatim", "3 temuan", "warning"],
              ["IDPEL duplikat", "1 temuan", "danger"],
              ["Periode tidak valid", "4 temuan", "warning"],
              ["Retry DEAD", "12 temuan", "warning"],
              ["Staging tertunda", "28 temuan", "info"],
              ["Nominal negatif", "0 temuan", "success"],
            ].map(([label, value, tone]) => (
              <div key={String(label)} className="flex items-center justify-between rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                <span className="text-[10px] font-medium text-[color:var(--text-soft)]">{label}</span>
                <Badge tone={tone as "warning" | "danger" | "info" | "success"}>{value}</Badge>
              </div>
            ))}
          </div>
          <div className="mt-3 rounded-lg border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2 text-[10px] leading-4 text-[color:var(--success-strong)]">
            <span className="font-semibold">Guardrail:</span> audit hanya membaca data. Perbaikan harus melalui preview, persetujuan Admin, dan audit log.
          </div>
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Temuan Audit" description="Review sampel dan status" noPadding contentClassName="p-4">
        <DataTable data={findings} columns={columns} searchPlaceholder="Cari pemeriksaan, entitas..." pageSize={8} />
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-2">
        <SectionCard title="Preview Perbaikan" description="Contoh alur aman">
          <ConfirmAction label="Preview perbaikan" title="Preview perbaikan data" description="Preview akan menampilkan baris terdampak, estimasi perubahan, dan rollback plan sebelum persetujuan." message="Preview perbaikan demo dibuat. Tidak ada query yang dieksekusi." confirmLabel="Buka preview" variant="default" icon={<Sparkles className="h-3.5 w-3.5" />} />
          <p className="mt-2 text-[10px] leading-4 text-[color:var(--muted-2)]">Perbaikan nyata tidak tersedia pada prototype ini.</p>
        </SectionCard>
        <SectionCard title="Audit History" description="5 audit terakhir">
          <div className="space-y-1.5">
            {["06 Des 14:10 · 48 temuan", "05 Des 09:00 · 46 temuan", "04 Des 09:00 · 51 temuan", "03 Des 09:00 · 49 temuan", "02 Des 09:00 · 55 temuan"].map((item) => (
              <div key={item} className="flex items-center gap-2 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-1.5 text-[10px] text-[color:var(--muted)]"><CheckCircle2 className="h-3 w-3 text-[color:var(--success)]" /> {item}</div>
            ))}
          </div>
        </SectionCard>
      </div>
    </div>
  );
}
