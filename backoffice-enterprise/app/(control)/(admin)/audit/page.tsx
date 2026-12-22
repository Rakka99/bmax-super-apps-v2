"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { CheckCircle2, Download, Eye, History, ShieldAlert, ShieldCheck } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Select } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { auditEntries } from "@/lib/demo-data";
import { formatDateTime } from "@/lib/format";
import type { AuditEntry } from "@/lib/types";

export default function AuditPage() {
  const [role, setRole] = React.useState("SEMUA");
  const [status, setStatus] = React.useState("SEMUA");
  const [selected, setSelected] = React.useState<AuditEntry | null>(null);
  const filtered = auditEntries.filter((entry) => (role === "SEMUA" || entry.role === role) && (status === "SEMUA" || entry.status === status));

  const columns: ColumnDef<AuditEntry, any>[] = [
    { accessorKey: "timestamp", header: "Waktu", cell: ({ row }) => <span className="whitespace-nowrap text-[10px] text-[color:var(--muted)]">{formatDateTime(row.original.timestamp)}</span> },
    { accessorKey: "actor", header: "Aktor", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.actor}</span> },
    { accessorKey: "role", header: "Role", cell: ({ row }) => <Badge tone={row.original.role === "ADMIN" ? "info" : row.original.role === "SUPERVISOR" ? "success" : "violet"}>{row.original.role}</Badge> },
    { accessorKey: "action", header: "Aksi", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.action}</span> },
    { accessorKey: "target", header: "Target", cell: ({ row }) => <span className="block max-w-[180px] truncate text-[10px] text-[color:var(--muted)]">{row.original.target}</span> },
    { accessorKey: "ip", header: "IP" },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelected(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="ADMINISTRATION · AUDIT"
        title="Audit Trail"
        description="Jejak aksi kritikal dari server dan simulasi. Setiap tindakan sensitif harus dapat ditelusuri."
        icon={<History className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><ShieldCheck className="h-3 w-3" /> Append-only demo</Badge>
            <DemoButton variant="secondary" size="sm" message="Export audit demo disiapkan sebagai CSV simulasi." title="Export audit"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Audit" value={auditEntries.length} icon={<History className="h-4 w-4" />} note="Snapshot demo" />
        <StatCard label="Success" value={auditEntries.filter((entry) => entry.status === "SUCCESS").length} icon={<CheckCircle2 className="h-4 w-4" />} note="Aksi berhasil" tone="green" />
        <StatCard label="Denied" value={auditEntries.filter((entry) => entry.status === "DENIED").length} icon={<ShieldAlert className="h-4 w-4" />} note="Akses ditolak" tone="red" />
        <StatCard label="Simulated" value={auditEntries.filter((entry) => entry.status === "SIMULATED").length} icon={<ShieldCheck className="h-4 w-4" />} note="Aksi demo" tone="violet" />
      </div>

      <SectionCard className="mt-4" title="Audit Log" description="Filter role dan status" noPadding contentClassName="p-4">
        <DataTable
          data={filtered}
          columns={columns}
          searchPlaceholder="Cari aktor, aksi, target..."
          pageSize={10}
          toolbar={
            <>
              <Select value={role} onChange={(event) => setRole(event.target.value)} className="h-8 w-[126px] text-[10px]">
                <option value="SEMUA">Semua role</option>
                <option value="ADMIN">Admin</option>
                <option value="SUPERVISOR">Supervisor</option>
                <option value="BILLER">Biller</option>
              </Select>
              <Select value={status} onChange={(event) => setStatus(event.target.value)} className="h-8 w-[120px] text-[10px]">
                <option value="SEMUA">Semua status</option>
                <option value="SUCCESS">Success</option>
                <option value="DENIED">Denied</option>
                <option value="SIMULATED">Simulated</option>
              </Select>
            </>
          }
        />
      </SectionCard>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Aktivitas Kritikal" description="6 aksi terbaru" className="xl:col-span-2">
          <div className="space-y-1.5">
            {auditEntries.slice(0, 6).map((entry) => (
              <div key={entry.id} className="flex items-start gap-2.5 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className={`mt-1 h-1.5 w-1.5 shrink-0 rounded-full ${entry.status === "SUCCESS" ? "bg-[var(--success)]" : entry.status === "DENIED" ? "bg-[var(--danger)]" : "bg-[var(--violet)]"}`} />
                <div className="min-w-0 flex-1"><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{entry.actor} · {entry.action}</p><p className="text-[9px] text-[color:var(--muted-2)]">{entry.target} · {formatDateTime(entry.timestamp)}</p></div>
                <StatusBadge status={entry.status} />
              </div>
            ))}
          </div>
        </SectionCard>
        <SectionCard title="Kebijakan Audit" description="Retention & keamanan">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• Audit bersifat append-only.</li>
            <li>• Retensi demo 90 hari.</li>
            <li>• Aksi sensitif mencatat aktor, target, alasan, dan hasil.</li>
            <li>• Denied access tetap dicatat.</li>
            <li>• Tidak ada data audit produksi pada prototype.</li>
          </ul>
        </SectionCard>
      </div>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="info" className="w-fit"><History className="h-3 w-3" /> Audit detail</Badge>
            <DialogTitle>{selected?.action}</DialogTitle>
            <DialogDescription>{selected?.actor} · {selected?.role}</DialogDescription>
          </DialogHeader>
          <div className="grid grid-cols-2 gap-2.5 px-5 py-4">
            {[["Waktu", selected ? formatDateTime(selected.timestamp) : "—"], ["Target", selected?.target], ["IP", selected?.ip], ["Status", selected?.status]].map(([label, value]) => (
              <div key={String(label)} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">{label}</p><p className="mt-0.5 text-[11px] font-semibold text-[color:var(--text-soft)]">{value}</p></div>
            ))}
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
