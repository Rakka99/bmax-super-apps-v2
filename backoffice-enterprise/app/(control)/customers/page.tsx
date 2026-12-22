"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Download, Eye, MapPin, Plus, ShieldCheck, UserRound, Users } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Select } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { CustomerForm } from "@/components/forms/customer-form";
import { DemoButton } from "@/components/demo-button";
import { useSession } from "@/components/layout/session-provider";
import { billings, customers } from "@/lib/demo-data";
import { scopeByUlp } from "@/lib/scope";
import { formatCurrency, formatNumber } from "@/lib/format";
import type { Customer } from "@/lib/types";

export default function CustomersPage() {
  const session = useSession();
  const [category, setCategory] = React.useState("SEMUA");
  const [status, setStatus] = React.useState("SEMUA");
  const [selected, setSelected] = React.useState<Customer | null>(null);
  const [addOpen, setAddOpen] = React.useState(false);

  const scoped = React.useMemo(() => scopeByUlp(customers, session), [session]);
  const filtered = scoped.filter((customer) => (category === "SEMUA" || customer.category === category) && (status === "SEMUA" || customer.status === status));
  const customerBillings = selected ? billings.filter((billing) => billing.idpel === selected.idpel).slice(0, 5) : [];

  const columns: ColumnDef<Customer, any>[] = [
    {
      accessorKey: "idpel",
      header: "IDPEL",
      cell: ({ row }) => <span className="font-mono text-[11px] font-semibold text-[color:var(--text-soft)]">{row.original.idpel}</span>,
    },
    {
      accessorKey: "rbm",
      header: "RBM",
      cell: ({ row }) => <span className="font-mono text-[10px] text-[color:var(--muted)]">{row.original.rbm}</span>,
    },
    {
      accessorKey: "name",
      header: "Pelanggan",
      cell: ({ row }) => (
        <div className="min-w-0">
          <p className="truncate text-[11px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</p>
          <p className="mt-0.5 max-w-[240px] truncate text-[9px] text-[color:var(--muted-2)]">{row.original.address}</p>
        </div>
      ),
    },
    { accessorKey: "ulp", header: "ULP", cell: ({ row }) => <span className="text-[10px]">{row.original.ulp}</span> },
    { accessorKey: "tariff", header: "Tarif", cell: ({ row }) => <Badge tone="neutral">{row.original.tariff} · {formatNumber(row.original.power)} VA</Badge> },
    { accessorKey: "category", header: "Kategori", cell: ({ row }) => <Badge tone={row.original.category === "PREVENTIF" ? "info" : row.original.category === "KOREKTIF" ? "warning" : "violet"}>{row.original.category}</Badge> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "bill", header: "Tagihan", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{formatCurrency(row.original.bill)}</span> },
    {
      id: "actions",
      header: "",
      cell: ({ row }) => (
        <Button type="button" variant="ghost" size="sm" onClick={() => setSelected(row.original)}>
          <Eye className="h-3.5 w-3.5" /> Detail
        </Button>
      ),
    },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="OPERATIONAL · DATA PELANGGAN"
        title="Manajemen Pelanggan"
        description={`${formatNumber(scoped.length)} pelanggan dalam cakupan ${session.role === "ADMIN" ? "semua ULP" : session.ulp}. Pencarian, filter kategori, status, dan detail pelanggan.`}
        icon={<Users className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="info" className="hidden sm:inline-flex"><ShieldCheck className="h-3 w-3" /> {session.role === "ADMIN" ? "Semua ULP" : session.ulp}</Badge>
            <DemoButton variant="secondary" size="sm" message="Export pelanggan demo dibuat sebagai CSV simulasi." title="Export pelanggan">
              <Download className="h-3.5 w-3.5" /> Export
            </DemoButton>
            <Button size="sm" onClick={() => setAddOpen(true)} disabled={session.role === "BILLER"} title={session.role === "BILLER" ? "Biller hanya dapat membaca data demo" : "Tambah pelanggan demo"}><Plus className="h-3.5 w-3.5" /> Tambah</Button>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Pelanggan" value={scoped.length} icon={<Users className="h-4 w-4" />} note="Dalam cakupan role" />
        <StatCard label="Aktif" value={scoped.filter((item) => item.status === "AKTIF").length} icon={<UserRound className="h-4 w-4" />} note="Siap operasional" tone="green" />
        <StatCard label="Preventif" value={scoped.filter((item) => item.category === "PREVENTIF").length} icon={<ShieldCheck className="h-4 w-4" />} note="Kategori terbanyak" tone="cyan" />
        <StatCard label="Total Tagihan" value={scoped.reduce((total, item) => total + item.bill, 0)} format="currency" icon={<MapPin className="h-4 w-4" />} note="Estimasi periode aktif" tone="amber" />
      </div>

      <SectionCard className="mt-4" title="Daftar Pelanggan" description="Klik detail untuk melihat profil dan riwayat tagihan" noPadding contentClassName="p-4">
        <DataTable
          data={filtered}
          columns={columns}
          searchPlaceholder="Cari nama, IDPEL, ULP..."
          pageSize={8}
          toolbar={
            <>
              <Select value={category} onChange={(event) => setCategory(event.target.value)} className="h-8 w-[122px] text-[10px]">
                <option value="SEMUA">Semua kategori</option>
                <option value="PREVENTIF">Preventif</option>
                <option value="KOREKTIF">Korektif</option>
                <option value="IRISAN">Irisan</option>
              </Select>
              <Select value={status} onChange={(event) => setStatus(event.target.value)} className="h-8 w-[110px] text-[10px]">
                <option value="SEMUA">Semua status</option>
                <option value="AKTIF">Aktif</option>
                <option value="NONAKTIF">Nonaktif</option>
              </Select>
            </>
          }
          mobileCard={(customer) => (
            <div>
              <div className="flex items-start justify-between gap-2">
                <div>
                  <p className="text-xs font-semibold text-[color:var(--text)]">{customer.name}</p>
                  <p className="mt-0.5 font-mono text-[10px] text-[color:var(--muted-2)]">{customer.idpel}</p>
                  <p className="mt-0.5 text-[9px] text-[color:var(--muted-3)]">{customer.rbm} · {customer.meterNo}</p>
                </div>
                <StatusBadge status={customer.status} />
              </div>
              <div className="mt-2 flex flex-wrap items-center gap-1.5">
                <Badge tone="neutral">{customer.ulp}</Badge>
                <Badge tone={customer.category === "PREVENTIF" ? "info" : customer.category === "KOREKTIF" ? "warning" : "violet"}>{customer.category}</Badge>
              </div>
              <div className="mt-2 flex items-center justify-between">
                <span className="text-xs font-semibold text-[color:var(--text-soft)]">{formatCurrency(customer.bill)}</span>
                <Button variant="ghost" size="sm" onClick={() => setSelected(customer)}>Detail <Eye className="h-3 w-3" /></Button>
              </div>
            </div>
          )}
        />
      </SectionCard>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent className="max-w-xl">
          <DialogHeader>
            <DialogBadge />
            <DialogTitle>{selected?.name}</DialogTitle>
            <DialogDescription>{selected?.idpel} · {selected?.ulp} · {selected?.tariff} / {formatNumber(selected?.power ?? 0)} VA</DialogDescription>
          </DialogHeader>
          <div className="scroll-thin overflow-y-auto px-5 py-4">
            <div className="grid grid-cols-2 gap-2.5">
              {[
                ["Kategori", selected?.category],
                ["Status", selected?.status],
                ["Tagihan", formatCurrency(selected?.bill ?? 0)],
                ["Telepon", selected?.phone],
                ["Alamat", selected?.address],
                ["RBM", selected?.rbm],
                ["No Meter", selected?.meterNo],
                ["Gardu", selected?.gardu],
                ["Tiang", selected?.tiang],
                ["Koordinat", `${selected?.lat}, ${selected?.lng}`],
              ].map(([label, value]) => (
                <div key={String(label)} className={`rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2 ${label === "Alamat" ? "col-span-2" : ""}`}>
                  <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">{label}</p>
                  <p className="mt-0.5 text-[11px] font-medium text-[color:var(--text-soft)]">{value}</p>
                </div>
              ))}
            </div>
            <p className="mb-2 mt-4 text-[10px] font-bold uppercase tracking-[0.12em] text-[color:var(--muted-2)]">Riwayat tagihan</p>
            <div className="space-y-1.5">
              {customerBillings.length ? customerBillings.map((billing) => (
                <div key={billing.id} className="flex items-center justify-between rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                  <div>
                    <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{billing.period} · {billing.category}</p>
                    <p className="text-[9px] text-[color:var(--muted-2)]">{billing.biller}</p>
                  </div>
                  <div className="text-right">
                    <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{formatCurrency(billing.amount)}</p>
                    <StatusBadge status={billing.status} />
                  </div>
                </div>
              )) : <p className="text-[10px] text-[color:var(--muted-2)]">Belum ada tagihan pada data demo.</p>}
            </div>
          </div>
        </DialogContent>
      </Dialog>

      <Dialog open={addOpen} onOpenChange={setAddOpen}>
        <DialogContent className="max-w-2xl">
          <DialogHeader>
            <Badge tone="warning" className="w-fit">SIMULASI</Badge>
            <DialogTitle>Tambah pelanggan demo</DialogTitle>
            <DialogDescription>Formulir divalidasi dengan Zod. Data tidak dikirim ke database produksi.</DialogDescription>
          </DialogHeader>
          <div className="scroll-thin overflow-y-auto px-5 py-4">
            <CustomerForm onSuccess={() => setAddOpen(false)} />
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}

function DialogBadge() {
  return <Badge tone="info" className="mb-1 w-fit"><UserRound className="h-3 w-3" /> Profil pelanggan</Badge>;
}
