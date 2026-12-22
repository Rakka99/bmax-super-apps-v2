"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Eye, ShieldCheck, UserCog, Users, Trophy, Download, TrendingUp } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { BarTrend, DonutChart } from "@/components/charts";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { useSession } from "@/components/layout/session-provider";
import { billers } from "@/lib/demo-data";
import { scopeByUlp } from "@/lib/scope";
import { formatNumber } from "@/lib/format";
import type { Biller } from "@/lib/types";

export default function BillersPage() {
  const session = useSession();
  const [selected, setSelected] = React.useState<Biller | null>(null);
  const scoped = React.useMemo(() => scopeByUlp(billers, session), [session]);
  const online = scoped.filter((biller) => biller.status === "ONLINE").length;
  const needAction = scoped.filter((biller) => biller.status === "PERLU TINDAKAN").length;
  const totalPaid = scoped.reduce((total, biller) => total + biller.paid, 0);
  const totalUnpaid = scoped.reduce((total, biller) => total + biller.unpaid, 0);
  const avgRate = scoped.length ? scoped.reduce((total, biller) => total + biller.collectionRate, 0) / scoped.length : 0;
  const topBillmen = [...scoped].sort((a, b) => b.paid - a.paid).slice(0, 8).map((biller) => ({
    name: biller.name.split(" ")[0],
    lunas: biller.paid,
    belum: biller.unpaid,
  }));

  const columns: ColumnDef<Biller, any>[] = [
    {
      accessorKey: "name",
      header: "Biller",
      cell: ({ row }) => (
        <div className="flex items-center gap-2">
          <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[9px] font-bold text-[color:var(--primary-strong)]">{row.original.name.slice(0, 1)}</span>
          <div>
            <p className="text-[11px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</p>
            <p className="text-[9px] text-[color:var(--muted-2)]">{row.original.username}</p>
          </div>
        </div>
      ),
    },
    { accessorKey: "ulp", header: "ULP", cell: ({ row }) => <span className="text-[10px]">{row.original.ulp}</span> },
    { accessorKey: "customers", header: "Pelanggan", cell: ({ row }) => formatNumber(row.original.customers) },
    { accessorKey: "paid", header: "Lunas", cell: ({ row }) => <span className="font-semibold">{formatNumber(row.original.paid)}</span> },
    {
      accessorKey: "collectionRate",
      header: "Collection",
      cell: ({ row }) => (
        <div className="flex items-center gap-2">
          <Progress value={row.original.collectionRate} tone={row.original.collectionRate >= 85 ? "green" : "amber"} className="h-1.5 w-16" />
          <span className="text-[10px] font-semibold">{row.original.collectionRate}%</span>
        </div>
      ),
    },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelected(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  const masterColumns: ColumnDef<Biller, any>[] = [
    { accessorKey: "code", header: "Kode", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.code}</span> },
    { accessorKey: "name", header: "Nama Petugas", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.name}</span> },
    { accessorKey: "username", header: "Username", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.username}</span> },
    { accessorKey: "ulp", header: "ULP" },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="OPERATIONAL · BILLMAN"
        title="Manajemen Billman"
        description="Performa petugas lapangan, beban pelanggan, collection rate, dan master data billman."
        icon={<UserCog className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><ShieldCheck className="h-3 w-3" /> {session.role === "ADMIN" ? "Semua ULP" : session.ulp}</Badge>
            <DemoButton variant="secondary" size="sm" message="Export performa billman demo dibuat sebagai CSV simulasi." title="Export billman"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Billman" value={scoped.length} icon={<UserCog className="h-4 w-4" />} note="Dalam cakupan" />
        <StatCard label="Online" value={online} icon={<Users className="h-4 w-4" />} note="Aktif hari ini" tone="green" />
        <StatCard label="Perlu Tindakan" value={needAction} icon={<ShieldCheck className="h-4 w-4" />} note="Mock GPS / offline" tone="amber" />
        <StatCard label="Total Lunas" value={totalPaid} icon={<Trophy className="h-4 w-4" />} note="Tagihan terselesaikan" tone="violet" />
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          className="xl:col-span-2"
          title="Billed by Billman"
          description="Tagihan lunas dan belum lunas per petugas"
          action={<Badge tone="info">Top 8</Badge>}
        >
          <BarTrend
            data={topBillmen}
            xKey="name"
            height={300}
            layout="vertical"
            series={[
              { key: "lunas", label: "Lunas", color: "var(--chart-1)" },
              { key: "belum", label: "Belum", color: "var(--chart-muted)" },
            ]}
          />
        </SectionCard>

        <SectionCard title="Share of Collection" description="Kontribusi lunas vs belum" action={<Badge tone="success"><TrendingUp className="h-3 w-3" /> {avgRate.toFixed(1)}%</Badge>}>
          <DonutChart
            data={[
              { name: "Lunas", value: totalPaid, color: "var(--success)" },
              { name: "Belum", value: totalUnpaid, color: "var(--warning)" },
            ]}
            centerValue={`${avgRate.toFixed(1)}%`}
            centerLabel="Avg collection"
            height={210}
          />
          <div className="mt-2 space-y-1.5">
            {scoped.slice().sort((a, b) => b.paid - a.paid).slice(0, 4).map((biller) => (
              <div key={biller.id} className="flex items-center gap-2 rounded-lg border border-[color:var(--border-soft)] bg-[var(--surface-soft)] px-2.5 py-1.5">
                <span className="flex h-6 w-6 items-center justify-center rounded-md bg-[var(--primary-soft)] text-[9px] font-bold text-[color:var(--primary-strong)]">{biller.name.slice(0, 1)}</span>
                <div className="min-w-0 flex-1">
                  <p className="truncate text-[10px] font-semibold text-[color:var(--text-soft)]">{biller.name}</p>
                  <p className="text-[9px] text-[color:var(--muted)]">{formatNumber(biller.paid)} lunas</p>
                </div>
                <span className="text-[10px] font-semibold text-[color:var(--success-strong)]">{biller.collectionRate}%</span>
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <SectionCard className="mt-4" title="Billman & Master Data" description="Dua tab: performa operasional dan master petugas" noPadding contentClassName="p-4">
        <Tabs defaultValue="performance">
          <TabsList>
            <TabsTrigger value="performance"><Trophy className="h-3.5 w-3.5" /> Performa</TabsTrigger>
            <TabsTrigger value="master"><UserCog className="h-3.5 w-3.5" /> Billman Master</TabsTrigger>
          </TabsList>
          <TabsContent value="performance">
            <DataTable
              data={scoped}
              columns={columns}
              searchPlaceholder="Cari nama Billman, username..."
              pageSize={8}
              mobileCard={(biller) => (
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <p className="text-xs font-semibold text-[color:var(--text)]">{biller.name}</p>
                      <p className="text-[10px] text-[color:var(--muted-2)]">{biller.username} · {biller.ulp}</p>
                    </div>
                    <StatusBadge status={biller.status} />
                  </div>
                  <div className="mt-2 flex items-center justify-between text-[10px]">
                    <span className="text-[color:var(--muted)]">{biller.paid} lunas / {biller.customers} pelanggan</span>
                    <span className="font-semibold text-[color:var(--success-strong)]">{biller.collectionRate}%</span>
                  </div>
                  <Progress className="mt-1.5" value={biller.collectionRate} tone={biller.collectionRate >= 85 ? "green" : "amber"} />
                  <div className="mt-2 flex justify-end"><Button variant="ghost" size="sm" onClick={() => setSelected(biller)}>Detail <Eye className="h-3 w-3" /></Button></div>
                </div>
              )}
            />
          </TabsContent>
          <TabsContent value="master">
            <DataTable data={scoped} columns={masterColumns} searchPlaceholder="Cari kode, nama, username..." pageSize={8} />
          </TabsContent>
        </Tabs>
      </SectionCard>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="info" className="w-fit"><UserCog className="h-3 w-3" /> Detail Billman</Badge>
            <DialogTitle>{selected?.name}</DialogTitle>
            <DialogDescription>{selected?.username} · {selected?.code} · {selected?.ulp}</DialogDescription>
          </DialogHeader>
          <div className="space-y-3 px-5 py-4">
            <div className="grid grid-cols-2 gap-2.5">
              {[
                ["Status", selected?.status],
                ["Pelanggan", formatNumber(selected?.customers ?? 0)],
                ["Lunas", formatNumber(selected?.paid ?? 0)],
                ["Belum", formatNumber(selected?.unpaid ?? 0)],
              ].map(([label, value]) => (
                <div key={String(label)} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                  <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">{label}</p>
                  <p className="mt-0.5 text-[11px] font-semibold text-[color:var(--text-soft)]">{value}</p>
                </div>
              ))}
            </div>
            <div>
              <div className="mb-1 flex justify-between text-[10px] font-semibold"><span className="text-[color:var(--muted)]">Collection rate</span><span className="text-[color:var(--success-strong)]">{selected?.collectionRate}%</span></div>
              <Progress value={selected?.collectionRate ?? 0} tone={(selected?.collectionRate ?? 0) >= 85 ? "green" : "amber"} />
            </div>
            <p className="text-[10px] leading-4 text-[color:var(--muted-2)]">Data ini adalah simulasi. Detail GPS, provider, dan aktivitas dapat dilihat pada Mapping Lapangan.</p>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
