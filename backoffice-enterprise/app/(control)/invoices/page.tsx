"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { CreditCard, Download, Eye, FileText, Printer, ReceiptText, Wallet } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { useSession } from "@/components/layout/session-provider";
import { customers, invoices, payments, printHistory } from "@/lib/demo-data";
import { scopeByCustomerName } from "@/lib/scope";
import { formatCurrency, formatDateTime } from "@/lib/format";
import type { Invoice } from "@/lib/types";

export default function InvoicesPage() {
  const session = useSession();
  const [selected, setSelected] = React.useState<Invoice | null>(null);
  const scopedInvoices = React.useMemo(() => scopeByCustomerName(invoices, customers, session), [session]);
  const scopedPayments = React.useMemo(() => scopeByCustomerName(payments, customers, session), [session]);
  const scopedPrints = React.useMemo(() => scopeByCustomerName(printHistory, customers, session), [session]);
  const paid = scopedInvoices.filter((item) => item.status === "PAID").length;
  const total = scopedInvoices.reduce((sum, item) => sum + item.amount, 0);

  const invoiceColumns: ColumnDef<Invoice, any>[] = [
    { accessorKey: "invoiceNo", header: "Invoice", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.invoiceNo}</span> },
    { accessorKey: "customer", header: "Pelanggan", cell: ({ row }) => <span className="font-semibold text-[color:var(--text-soft)]">{row.original.customer}</span> },
    { accessorKey: "period", header: "Periode", cell: ({ row }) => <Badge tone="neutral">{row.original.period}</Badge> },
    { accessorKey: "amount", header: "Nominal", cell: ({ row }) => <span className="font-semibold">{formatCurrency(row.original.amount)}</span> },
    { accessorKey: "method", header: "Metode", cell: ({ row }) => <span className="text-[10px]">{row.original.method}</span> },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelected(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  const paymentColumns: ColumnDef<(typeof payments)[number], any>[] = [
    { accessorKey: "reference", header: "Referensi", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.reference}</span> },
    { accessorKey: "invoiceNo", header: "Invoice", cell: ({ row }) => <span className="font-mono text-[10px]">{row.original.invoiceNo}</span> },
    { accessorKey: "customer", header: "Pelanggan" },
    { accessorKey: "amount", header: "Nominal", cell: ({ row }) => <span className="font-semibold">{formatCurrency(row.original.amount)}</span> },
    { accessorKey: "method", header: "Metode" },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "paidAt", header: "Waktu", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.paidAt)}</span> },
  ];

  const printColumns: ColumnDef<(typeof printHistory)[number], any>[] = [
    { accessorKey: "invoiceNo", header: "Invoice", cell: ({ row }) => <span className="font-mono text-[10px] font-semibold text-[color:var(--text-soft)]">{row.original.invoiceNo}</span> },
    { accessorKey: "customer", header: "Pelanggan" },
    { accessorKey: "biller", header: "Biller" },
    { accessorKey: "printedAt", header: "Waktu cetak", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.printedAt)}</span> },
    { accessorKey: "copies", header: "Salinan" },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status === "BERHASIL" ? "SUCCESS" : row.original.status === "GAGAL" ? "FAILED" : "MONITORING"} /> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="OPERATIONAL · INVOICE"
        title="Invoice & Pembayaran"
        description="Dokumen invoice, pembayaran, dan riwayat cetak biller. Termasuk invoice monitoring dan status pembayaran."
        icon={<FileText className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="info" className="hidden sm:inline-flex">Periode 202612</Badge>
            <DemoButton variant="secondary" size="sm" message="Export invoice demo disiapkan sebagai CSV simulasi." title="Export invoice"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total Invoice" value={scopedInvoices.length} icon={<FileText className="h-4 w-4" />} note="Baris demo" />
        <StatCard label="Invoice Lunas" value={paid} icon={<Wallet className="h-4 w-4" />} note="Status PAID" tone="green" />
        <StatCard label="Nilai Invoice" value={total} format="currency" icon={<ReceiptText className="h-4 w-4" />} note="Akumulasi demo" tone="cyan" />
        <StatCard label="Riwayat Cetak" value={scopedPrints.length} icon={<Printer className="h-4 w-4" />} note="Termasuk monitoring" tone="violet" />
      </div>

      <SectionCard className="mt-4" title="Dokumen & Riwayat" description="Invoice, pembayaran, dan log cetak" noPadding contentClassName="p-4">
        <Tabs defaultValue="invoices">
          <TabsList>
            <TabsTrigger value="invoices"><FileText className="h-3.5 w-3.5" /> Invoice</TabsTrigger>
            <TabsTrigger value="payments"><CreditCard className="h-3.5 w-3.5" /> Pembayaran</TabsTrigger>
            <TabsTrigger value="prints"><Printer className="h-3.5 w-3.5" /> Riwayat Cetak</TabsTrigger>
          </TabsList>
          <TabsContent value="invoices">
            <DataTable
              data={scopedInvoices}
              columns={invoiceColumns}
              searchPlaceholder="Cari invoice, pelanggan..."
              pageSize={8}
              mobileCard={(invoice) => (
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div><p className="text-xs font-semibold text-[color:var(--text)]">{invoice.customer}</p><p className="mt-0.5 font-mono text-[9px] text-[color:var(--muted-2)]">{invoice.invoiceNo}</p></div>
                    <StatusBadge status={invoice.status} />
                  </div>
                  <div className="mt-2 flex items-center justify-between"><Badge tone="neutral">{invoice.period}</Badge><span className="text-xs font-semibold">{formatCurrency(invoice.amount)}</span></div>
                  <div className="mt-2 flex justify-end"><Button variant="ghost" size="sm" onClick={() => setSelected(invoice)}>Detail <Eye className="h-3 w-3" /></Button></div>
                </div>
              )}
            />
          </TabsContent>
          <TabsContent value="payments">
            <DataTable data={scopedPayments} columns={paymentColumns} searchPlaceholder="Cari referensi, invoice, pelanggan..." pageSize={8} />
          </TabsContent>
          <TabsContent value="prints">
            <DataTable data={scopedPrints} columns={printColumns} searchPlaceholder="Cari invoice, pelanggan, biller..." pageSize={8} />
          </TabsContent>
        </Tabs>
      </SectionCard>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <Badge tone="info" className="w-fit"><FileText className="h-3 w-3" /> Invoice demo</Badge>
            <DialogTitle>{selected?.invoiceNo}</DialogTitle>
            <DialogDescription>{selected?.customer} · {selected?.period}</DialogDescription>
          </DialogHeader>
          <div className="space-y-3 px-5 py-4">
            <div className="rounded-xl border border-[color:var(--border-strong)] bg-[linear-gradient(145deg,var(--surface-soft),var(--primary-soft))] p-4">
              <div className="flex items-start justify-between">
                <div><p className="text-[10px] font-bold uppercase tracking-[0.16em] text-[color:var(--primary)]">BMAX SuperApps</p><p className="text-[9px] text-[color:var(--muted-2)]">PLN Electricity Services</p></div>
                <StatusBadge status={selected?.status ?? "UNPAID"} />
              </div>
              <p className="mt-4 text-[10px] text-[color:var(--muted)]">Total tagihan</p>
              <p className="text-xl font-semibold tracking-tight text-[color:var(--text)]">{formatCurrency(selected?.amount ?? 0)}</p>
              <div className="mt-3 grid grid-cols-2 gap-2 text-[10px]">
                <div><span className="text-[color:var(--muted-2)]">Pelanggan</span><p className="font-semibold text-[color:var(--text-soft)]">{selected?.customer}</p></div>
                <div><span className="text-[color:var(--muted-2)]">IDPEL</span><p className="font-mono font-semibold text-[color:var(--text-soft)]">{selected?.idpel}</p></div>
                <div><span className="text-[color:var(--muted-2)]">Metode</span><p className="font-semibold text-[color:var(--text-soft)]">{selected?.method}</p></div>
                <div><span className="text-[color:var(--muted-2)]">Diterbitkan</span><p className="font-semibold text-[color:var(--text-soft)]">{selected ? formatDateTime(selected.issuedAt) : "—"}</p></div>
              </div>
            </div>
            <p className="text-[10px] leading-4 text-[color:var(--muted-2)]">Preview ini adalah simulasi UI. Tidak ada invoice produksi yang dibuat atau dikirim.</p>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
