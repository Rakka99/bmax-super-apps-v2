"use client";

import * as React from "react";
import Link from "next/link";
import {
  Activity,
  ArrowUpRight,
  BarChart3,
  Boxes,
  CalendarRange,
  Cpu,
  Database,
  Download,
  FileText,
  Gauge,
  LayoutGrid,
  RefreshCw,
  ReceiptText,
  Server,
  ShieldCheck,
  UserCog,
  Users,
  Wallet,
  Workflow,
  Zap,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { Stagger, StaggerItem } from "@/components/motion";
import { AreaTrend, BarTrend, DonutChart } from "@/components/charts";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { DemoButton } from "@/components/demo-button";
import { activity, billers, inquiryHourly, monthlyTrend, summary } from "@/lib/demo-data";
import { formatCompactCurrency, formatCurrency, formatNumber } from "@/lib/format";

const paid = 77250;
const unpaid = 9793;

const quarterlyTrend = [
  { month: "Q1", billings: 513000, paid: 438000, unpaid: 75000 },
  { month: "Q2", billings: 543000, paid: 474000, unpaid: 69000 },
  { month: "Q3", billings: 561000, paid: 497000, unpaid: 64000 },
  { month: "Q4", billings: 566624, paid: 504550, unpaid: 62074 },
];

const yearlyTrend = [
  { month: "2024", billings: 2010000, paid: 1720000, unpaid: 290000 },
  { month: "2025", billings: 2184000, paid: 1902000, unpaid: 282000 },
  { month: "2026", billings: 2183624, paid: 1915550, unpaid: 268074 },
];

const ranges = [
  { id: "monthly", label: "Monthly" },
  { id: "quarterly", label: "Quarterly" },
  { id: "yearly", label: "Yearly" },
] as const;

export default function AdminDashboardPage() {
  const [range, setRange] = React.useState<(typeof ranges)[number]["id"]>("monthly");
  const [section, setSection] = React.useState("overview");
  const chartData = range === "monthly" ? monthlyTrend : range === "quarterly" ? quarterlyTrend : yearlyTrend;

  const topBillers = [...billers].sort((a, b) => b.paid - a.paid).slice(0, 6).map((biller) => ({
    name: biller.name.split(" ")[0],
    lunas: biller.paid,
    belum: biller.unpaid,
  }));

  const quickNav = [
    { id: "overview", label: "Overview", icon: LayoutGrid },
    { id: "analytics", label: "Analytics", icon: BarChart3 },
    { id: "clients", label: "Billman", icon: Users },
    { id: "system", label: "System", icon: Server },
  ];

  function goTo(id: string) {
    setSection(id);
    document.getElementById(id)?.scrollIntoView({ behavior: "smooth", block: "start" });
  }

  return (
    <div>
      <PageHeader
        eyebrow="OVERVIEW · ADMIN GLOBAL"
        title="Selamat datang, Admin"
        description="Pusat kendali operasional Bmax SuperApps. Ringkasan pelanggan, tagihan, sinkronisasi, dan kesehatan sistem untuk periode Desember 2026."
        icon={<Gauge className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="info" className="hidden sm:inline-flex"><ShieldCheck className="h-3 w-3" /> Semua ULP</Badge>
            <DemoButton variant="secondary" size="sm" message="Export dashboard demo disiapkan sebagai CSV simulasi. Tidak ada file produksi yang diunduh." title="Export dashboard">
              <Download className="h-3.5 w-3.5" /> Export
            </DemoButton>
            <DemoButton size="sm" message="Data demo disegarkan dari generator lokal." title="Refresh demo" tone="success">
              <RefreshCw className="h-3.5 w-3.5" /> Refresh
            </DemoButton>
          </>
        }
      />

      <div className="mb-4 flex items-center gap-1.5 overflow-x-auto rounded-2xl border border-[color:var(--border)] bg-[var(--surface)]/70 p-1.5 shadow-sm backdrop-blur scroll-thin">
        {quickNav.map((item) => {
          const Icon = item.icon;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => goTo(item.id)}
              className={`inline-flex shrink-0 items-center gap-1.5 rounded-xl px-3 py-1.5 text-[10px] font-semibold transition ${section === item.id ? "bg-[var(--navy)] text-white shadow" : "text-[color:var(--muted)] hover:bg-[var(--primary-soft)] hover:text-[var(--primary-strong)]"}`}
            >
              <Icon className="h-3.5 w-3.5" /> {item.label}
            </button>
          );
        })}
      </div>

      <Stagger id="overview" className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StaggerItem><StatCard label="Total Pelanggan" value={summary.customers} icon={<Users className="h-4 w-4" />} delta={2.4} note="+3.412 bulan ini" /></StaggerItem>
        <StaggerItem><StatCard label="Total Tagihan" value={summary.billings} icon={<ReceiptText className="h-4 w-4" />} delta={1.8} note="Periode aktif" tone="cyan" /></StaggerItem>
        <StaggerItem><StatCard label="Total Billman" value={summary.billers} icon={<UserCog className="h-4 w-4" />} delta={0} note="106 aktif" tone="violet" /></StaggerItem>
        <StaggerItem><StatCard label="Total Invoice" value={summary.invoices} icon={<FileText className="h-4 w-4" />} delta={3.1} note="87.043 dokumen" tone="green" /></StaggerItem>
        <StaggerItem><StatCard label="Total Pembayaran" value={summary.payments} icon={<Wallet className="h-4 w-4" />} delta={4.6} note={formatCompactCurrency(428_500_000)} highlight /></StaggerItem>
        <StaggerItem><StatCard label="Sync Success Rate" value={summary.syncRate} format="percent" decimals={1} icon={<RefreshCw className="h-4 w-4" />} delta={0.4} note="Pitucode inquiry" tone="cyan" /></StaggerItem>
        <StaggerItem><StatCard label="Database Size" value={summary.dbSizeGb} format="decimal" decimals={1} suffix=" GB" icon={<Database className="h-4 w-4" />} delta={2.2} note="PostgreSQL healthy" tone="blue" /></StaggerItem>
        <StaggerItem><StatCard label="VPS CPU Usage" value={summary.vps.cpu} suffix="%" icon={<Cpu className="h-4 w-4" />} delta={-3.2} note="8 core · 16 GB RAM" tone="amber" /></StaggerItem>
      </Stagger>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          id="analytics"
          className="xl:col-span-2"
          title="Tren Tagihan & Kolektibilitas"
          description={range === "monthly" ? "12 bulan terakhir · jumlah tagihan, lunas, dan belum lunas" : range === "quarterly" ? "4 kuartal · agregasi triwulanan" : "3 tahun · agregasi tahunan"}
          action={
            <div className="flex flex-wrap items-center gap-1.5">
              <Badge tone="success">+1,8% YoY</Badge>
              <div className="flex rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] p-0.5">
                {ranges.map((item) => (
                  <button key={item.id} type="button" onClick={() => setRange(item.id)} className={`rounded-md px-2 py-1 text-[9px] font-bold uppercase tracking-wide transition ${range === item.id ? "bg-[var(--primary)] text-white shadow" : "text-[color:var(--muted)] hover:text-[color:var(--primary-strong)]"}`}>
                    {item.label}
                  </button>
                ))}
              </div>
            </div>
          }
        >
          <AreaTrend
            data={chartData}
            xKey="month"
            height={268}
            series={[
              { key: "billings", label: "Tagihan", color: "var(--chart-1)" },
              { key: "paid", label: "Lunas", color: "var(--chart-3)" },
              { key: "unpaid", label: "Belum lunas", color: "var(--chart-4)" },
            ]}
          />
        </SectionCard>

        <SectionCard title="Komposisi Tagihan" description="Periode Desember 2026">
          <DonutChart
            data={[
              { name: "Lunas", value: paid, color: "var(--success)" },
              { name: "Belum lunas", value: unpaid, color: "var(--warning)" },
            ]}
            centerValue="88,7%"
            centerLabel="Collection rate"
            height={232}
          />
          <div className="mt-2 grid grid-cols-2 gap-2">
            <div className="rounded-xl border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2">
              <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--success-strong)]">Lunas</p>
              <p className="mt-0.5 text-sm font-semibold text-[color:var(--text-strong)]">{formatNumber(paid)}</p>
            </div>
            <div className="rounded-xl border border-[color:var(--warning-border)] bg-[var(--warning-soft)] px-3 py-2">
              <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--warning-strong)]">Belum</p>
              <p className="mt-0.5 text-sm font-semibold text-[color:var(--text-strong)]">{formatNumber(unpaid)}</p>
            </div>
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          id="clients"
          title="Performa Billman Teratas"
          description="Berdasarkan jumlah tagihan lunas"
          className="xl:col-span-2"
          action={<Button asChild variant="ghost" size="sm"><Link href="/billers">Lihat semua <ArrowUpRight className="h-3.5 w-3.5" /></Link></Button>}
        >
          <BarTrend
            data={topBillers}
            xKey="name"
            height={250}
            layout="vertical"
            series={[
              { key: "lunas", label: "Lunas", color: "var(--chart-1)" },
              { key: "belum", label: "Belum", color: "var(--chart-muted)" },
            ]}
          />
        </SectionCard>

        <SectionCard title="Aktivitas Sinkronisasi" description="Inquiry per jam · hari ini" action={<Badge tone="success">Live demo</Badge>}>
          <AreaTrend
            data={inquiryHourly}
            xKey="hour"
            height={220}
            series={[
              { key: "success", label: "Sukses", color: "var(--success)" },
              { key: "failed", label: "Gagal", color: "var(--danger)" },
            ]}
          />
          <div className="mt-2 flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-white/60 px-3 py-2 text-[10px]">
            <span className="text-[color:var(--muted)]">Puncak inquiry</span>
            <span className="font-semibold text-[color:var(--text-soft)]">14:00 · 1.284 request</span>
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          title="Aktivitas Terbaru"
          description="Kejadian operasional dan perubahan status"
          className="xl:col-span-2"
          action={<Button asChild variant="ghost" size="sm"><Link href="/audit">Audit trail <ArrowUpRight className="h-3.5 w-3.5" /></Link></Button>}
        >
          <div className="space-y-1">
            {activity.map((item) => (
              <div key={item.id} className="flex items-start gap-3 rounded-xl px-2 py-2.5 transition hover:bg-[var(--surface-soft)]">
                <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${item.tone === "emerald" ? "bg-[var(--success)]" : item.tone === "amber" ? "bg-[var(--warning)]" : item.tone === "red" ? "bg-[var(--danger)]" : "bg-[var(--primary)]"}`} />
                <div className="min-w-0 flex-1">
                  <p className="text-[11px] font-semibold text-[color:var(--text-soft)]">{item.title}</p>
                  <p className="mt-0.5 text-[10px] text-[color:var(--muted)]">{item.detail}</p>
                </div>
                <span className="shrink-0 text-[9px] font-medium text-[color:var(--muted-3)]">{item.time}</span>
              </div>
            ))}
          </div>
        </SectionCard>

        <div className="space-y-4">
          <SectionCard id="system" title="Status Sistem" description="Snapshot demo · 14:30 WIB">
            <div className="space-y-2">
              {[
                { name: "PostgreSQL", status: "HEALTHY", detail: "42 koneksi", icon: Database },
                { name: "Redis", status: "RUNNING", detail: "2,1% CPU", icon: Zap },
                { name: "API Pitucode", status: "ONLINE", detail: "412 ms", icon: Workflow },
                { name: "Worker Inquiry", status: "RUNNING", detail: "42 queue", icon: Activity },
                { name: "Docker", status: "WARNING", detail: "1 restart", icon: Boxes },
                { name: "VPS", status: "ONLINE", detail: "uptime 18d", icon: Server },
              ].map((item) => {
                const Icon = item.icon;
                return (
                  <div key={item.name} className="flex items-center gap-2.5 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                    <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[color:var(--primary)]"><Icon className="h-3.5 w-3.5" /></span>
                    <div className="min-w-0 flex-1">
                      <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{item.name}</p>
                      <p className="text-[9px] text-[color:var(--muted-2)]">{item.detail}</p>
                    </div>
                    <StatusBadge status={item.status} />
                  </div>
                );
              })}
            </div>
          </SectionCard>

          <SectionCard title="Quick Actions" description="Akses cepat modul utama">
            <div className="grid grid-cols-2 gap-2">
              {[
                { href: "/customers", label: "Pelanggan", icon: Users },
                { href: "/billings", label: "Tagihan", icon: ReceiptText },
                { href: "/database", label: "Database", icon: Database },
                { href: "/vps", label: "VPS", icon: Server },
              ].map((item) => {
                const Icon = item.icon;
                return (
                  <Link key={item.href} href={item.href} className="group flex items-center gap-2 rounded-xl border border-[color:var(--border)] bg-white/60 px-2.5 py-2 text-[10px] font-semibold text-[color:var(--text-soft)] transition hover:border-[color:var(--primary-border-strong)] hover:text-[color:var(--primary-strong)]">
                    <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[color:var(--primary)]"><Icon className="h-3.5 w-3.5" /></span>
                    {item.label}
                    <ArrowUpRight className="ml-auto h-3 w-3 text-[color:var(--muted-3)] transition group-hover:text-[color:var(--primary-strong)]" />
                  </Link>
                );
              })}
            </div>
          </SectionCard>
        </div>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        {[
          { label: "Resource VPS", value: summary.vps.cpu, detail: "CPU 42% · RAM 63% · Disk 71%", tone: "blue" as const },
          { label: "Retry Queue", value: 42, detail: "174 job menunggu backoff", tone: "amber" as const },
          { label: "Storage Database", value: 71, detail: "4,8 GB dari 120 GB NVMe", tone: "violet" as const },
        ].map((item) => (
          <SectionCard key={item.label} title={item.label} description={item.detail}>
            <div className="flex items-end justify-between">
              <span className="text-2xl font-semibold tracking-tight text-[color:var(--text)]">{item.value}%</span>
              <Badge tone={item.tone === "amber" ? "warning" : item.tone === "violet" ? "violet" : "info"}>demo</Badge>
            </div>
            <Progress className="mt-3" value={item.value} tone={item.tone === "amber" ? "amber" : item.tone === "violet" ? "violet" : "blue"} />
          </SectionCard>
        ))}
      </div>

      <p className="mt-5 text-center text-[9px] font-medium uppercase tracking-[0.16em] text-[color:var(--muted-3)]">
        Demo data · tidak terhubung database produksi · {formatCurrency(428_500_000)} pembayaran tersimulasi
      </p>
    </div>
  );
}
