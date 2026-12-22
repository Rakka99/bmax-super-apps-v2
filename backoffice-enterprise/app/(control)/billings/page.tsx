"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Download, Eye, ReceiptText, Wallet, AlertCircle, CheckCircle2, ArrowUpRight } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Select } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { useSession } from "@/components/layout/session-provider";
import { billings, customers } from "@/lib/demo-data";
import { scopeByCustomerIdpel } from "@/lib/scope";
import { formatCurrency, formatNumber } from "@/lib/format";
import type { Billing } from "@/lib/types";

export default function BillingsPage() {
  const session = useSession();
  const [status, setStatus] = React.useState("SEMUA");
  const [category, setCategory] = React.useState("SEMUA");
  const [selected, setSelected] = React.useState<Billing | null>(null);

  const scopedCustomers = session.role === "ADMIN" ? customers : customers.filter((customer) => customer.ulp === session.ulp);
  const scoped = React.useMemo(() => scopeByCustomerIdpel(billings, customers, session), [session]);
  const filtered = scoped.filter((billing) => (status === "SEMUA" || billing.status === status) && (category === "SEMUA" || billing.category === category));
  const paidAmount = scoped.filter((item) => item.status === "PAID").reduce((total, item) => total + item.amount, 0);
  const unpaidAmount = scoped.filter((item) => item.status === "UNPAID").reduce((total, item) => total + item.amount, 0);
  const collection = paidAmount + unpaidAmount > 0 ? (paidAmount / (paidAmount + unpaidAmount)) * 100 : 0;

  const columns: ColumnDef<Billing, any>[] = [
    { accessorKey: "idpel", header: "IDPEL", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.idpel}</span> },
    { accessorKey: "customer", header: "Pelanggan", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.customer}</span> },
    { accessorKey: "period", header: "Periode", cell: ({ row }) => <Badge tone="neutral">{row.original.period}</Badge> },
    { accessorKey: "category", header: "Kategori", cell: ({ row }) => <Badge tone={row.original.category === "PREVENTIF" ? "info" : row.original.category === "KOREKTIF" ? "warning" : "violet"}>{row.original.category}</Badge> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "amount", header: "Nominal", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{formatCurrency(row.original.amount)}</span> },
    { accessorKey: "biller", header: "Billman", cell: ({ row }) => <span className="text-[10px]">{row.original.biller}</span> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelected(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  const transactionColumns: ColumnDef<Billing, any>[] = [
    { accessorKey: "idpel", header: "IDPEL", cell: ({ row }) => <span className="font-mono text-[10px] text-[color:var(--text-soft)]">{row.original.idpel}</span> },
    { accessorKey: "rbm", header: "RBM", cell: ({ row }) => <span className="font-mono text-[10px] text-[color:var(--muted)]">{row.original.rbm}</span> },
    { accessorKey: "customer", header: "Pelanggan", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.customer}</span> },
    { accessorKey: "rptag", header: "RPTAG", cell: ({ row }) => formatCurrency(row.original.rptag) },
    { accessorKey: "admin", header: "Admin", cell: ({ row }) => formatCurrency(row.original.admin) },
    { accessorKey: "amount", header: "Total", cell: ({ row }) => <span className="font-semibold">{formatCurrency(row.original.amount)}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "biller", header: "Billman", cell: ({ row }) => <span className="text-[10px]">{row.original.biller}</span> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="OPERATIONAL · TAGIHAN"
        title="Manajemen Tagihan"
        description="Tagihan periode Desember 2026 dengan filter status, kategori, dan rincian transaksi. Semua nominal adalah data demo."
        icon={<ReceiptText className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="info" className="hidden sm:inline-flex">Periode 202612</Badge>
            <DemoButton variant="secondary" size="sm" message="Export tagihan demo disiapkan sebagai CSV simulasi." title="Export tagihan">
              <Download className="h-3.5 w-3.5" /> Export
            </DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Tagihan" value={scoped.length} icon={<ReceiptText className="h-4 w-4" />} note="Baris demo" />
        <StatCard label="Nominal Lunas" value={paidAmount} format="currency" icon={<CheckCircle2 className="h-4 w-4" />} note={`${scoped.filter((item) => item.status === "PAID").length} tagihan`} tone="green" />
        <StatCard label="Nominal Belum" value={unpaidAmount} format="currency" icon={<AlertCircle className="h-4 w-4" />} note={`${scoped.filter((item) => item.status === "UNPAID").length} tagihan`} tone="amber" />
        <StatCard label="Collection Rate" value={collection} format="percent" decimals={1} icon={<Wallet className="h-4 w-4" />} note="Periode aktif" tone="cyan" />
      </div>

      <SectionCard className="mt-4" title="Tagihan & Transaksi" description="Tab Tagihan untuk operasional, Transaksi untuk data billing mentah" noPadding contentClassName="p-4">
        <Tabs defaultValue="bills">
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <TabsList>
              <TabsTrigger value="bills"><ReceiptText className="h-3.5 w-3.5" /> Tagihan</TabsTrigger>
              <TabsTrigger value="transactions"><Wallet className="h-3.5 w-3.5" /> Transaksi</TabsTrigger>
            </TabsList>
            <div className="flex gap-2">
              <Select value={status} onChange={(event) => setStatus(event.target.value)} className="h-8 w-[120px] text-[10px]">
                <option value="SEMUA">Semua status</option>
                <option value="PAID">Lunas</option>
                <option value="UNPAID">Belum lunas</option>
              </Select>
              <Select value={category} onChange={(event) => setCategory(event.target.value)} className="h-8 w-[122px] text-[10px]">
                <option value="SEMUA">Semua kategori</option>
                <option value="PREVENTIF">Preventif</option>
                <option value="KOREKTIF">Korektif</option>
                <option value="IRISAN">Irisan</option>
              </Select>
            </div>
          </div>
          <TabsContent value="bills">
            <DataTable
              data={filtered}
              columns={columns}
              searchPlaceholder="Cari IDPEL, pelanggan, biller..."
              pageSize={8}
              mobileCard={(billing) => (
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <p className="text-xs font-semibold text-[color:var(--text)]">{billing.customer}</p>
                      <p className="mt-0.5 font-mono text-[10px] text-[color:var(--muted-2)]">{billing.idpel} · {billing.period}</p>
                    </div>
                    <StatusBadge status={billing.status} />
                  </div>
                  <div className="mt-2 flex items-center justify-between">
                    <Badge tone={billing.category === "PREVENTIF" ? "info" : billing.category === "KOREKTIF" ? "warning" : "violet"}>{billing.category}</Badge>
                    <span className="text-xs font-semibold text-[color:var(--text-soft)]">{formatCurrency(billing.amount)}</span>
                  </div>
                  <div className="mt-2 flex items-center justify-between">
                    <span className="text-[10px] text-[color:var(--muted-2)]">{billing.biller}</span>
                    <Button variant="ghost" size="sm" onClick={() => setSelected(billing)}>Detail <Eye className="h-3 w-3" /></Button>
                  </div>
                </div>
              )}
            />
          </TabsContent>
          <TabsContent value="transactions">
            <DataTable
              data={filtered}
              columns={transactionColumns}
              searchPlaceholder="Cari transaksi, IDPEL..."
              pageSize={8}
              mobileCard={(billing) => (
                <div>
                  <div className="flex items-center justify-between">
                    <p className="text-xs font-semibold text-[color:var(--text)]">{billing.customer}</p>
                    <StatusBadge status={billing.status} />
                  </div>
                  <p className="mt-0.5 font-mono text-[10px] text-[color:var(--muted-2)]">{billing.idpel}</p>
                  <div className="mt-2 grid grid-cols-3 gap-2 text-[10px]">
                    <div><span className="text-[color:var(--muted-2)]">RPTAG</span><p className="font-semibold">{formatCurrency(billing.rptag)}</p></div>
                    <div><span className="text-[color:var(--muted-2)]">Admin</span><p className="font-semibold">{formatCurrency(billing.admin)}</p></div>
                    <div><span className="text-[color:var(--muted-2)]">Total</span><p className="font-semibold">{formatCurrency(billing.amount)}</p></div>
                  </div>
                </div>
              )}
            />
          </TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-2">
        <SectionCard title="Ringkasan Periode" description="Agregat data demo">
          <div className="grid grid-cols-2 gap-2 text-[11px]">
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><span className="text-[color:var(--muted-2)]">Total pelanggan</span><p className="font-semibold text-[color:var(--text-soft)]">{formatNumber(scopedCustomers.length)}</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><span className="text-[color:var(--muted-2)]">Total baris</span><p className="font-semibold text-[color:var(--text-soft)]">{formatNumber(scoped.length)}</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><span className="text-[color:var(--muted-2)]">Lunas</span><p className="font-semibold text-[color:var(--success-strong)]">{scoped.filter((item) => item.status === "PAID").length}</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><span className="text-[color:var(--muted-2)]">Belum</span><p className="font-semibold text-[color:var(--danger-strong)]">{scoped.filter((item) => item.status === "UNPAID").length}</p></div>
          </div>
        </SectionCard>
        <SectionCard title="Catatan Operasional" description="Batasan prototype">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Tidak ada perubahan status pembayaran ke database.</li>
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Filter status dan kategori bekerja pada data demo.</li>
            <li className="flex gap-2"><ArrowUpRight className="mt-0.5 h-3 w-3 shrink-0 text-[color:var(--primary)]" /> Detail transaksi menampilkan RPTAG, admin, dan total.</li>
          </ul>
        </SectionCard>
      </div>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="info" className="w-fit"><ReceiptText className="h-3 w-3" /> Detail tagihan</Badge>
            <DialogTitle>{selected?.customer}</DialogTitle>
            <DialogDescription>{selected?.idpel} · {selected?.period} · {selected?.biller}</DialogDescription>
          </DialogHeader>
          <div className="grid grid-cols-2 gap-2.5 px-5 py-4">
            {[
              ["Kategori", selected?.category],
              ["Status", selected?.status],
              ["RBM", selected?.rbm],
              ["RPTAG", formatCurrency(selected?.rptag ?? 0)],
              ["Admin", formatCurrency(selected?.admin ?? 0)],
              ["Total", formatCurrency(selected?.amount ?? 0)],
              ["Jatuh tempo", selected?.dueDate],
            ].map(([label, value]) => (
              <div key={String(label)} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">{label}</p>
                <p className="mt-0.5 text-[11px] font-semibold text-[color:var(--text-soft)]">{value}</p>
              </div>
            ))}
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
