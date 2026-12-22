"use client";

import * as React from "react";
import {
  AlertTriangle,
  ArrowUpRight,
  BarChart3,
  BatteryMedium,
  CheckCircle2,
  Clock,
  Gauge,
  LayoutGrid,
  MapPin,
  MapPinned,
  Navigation,
  ShieldCheck,
  Smartphone,
  Target,
  TrendingUp,
  Users,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { Stagger, StaggerItem } from "@/components/motion";
import { FieldMap } from "@/components/maps/field-map";
import { Progress } from "@/components/ui/progress";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Select } from "@/components/ui/input";
import { Button } from "@/components/ui/button";
import { DemoButton } from "@/components/demo-button";
import { activity, billers, billings, customers, gpsBillers, regions } from "@/lib/demo-data";
import { formatDate, formatNumber } from "@/lib/format";

const pdilSteps = [
  { label: "Pendataan", value: 100, tone: "green" as const },
  { label: "Pemutusan", value: 92, tone: "green" as const },
  { label: "Penagihan", value: 78, tone: "blue" as const },
  { label: "Pembayaran", value: 64, tone: "amber" as const },
  { label: "Lunas", value: 58, tone: "violet" as const },
];

export default function SupervisorDashboardPage() {
  const [region, setRegion] = React.useState("Semua ULP");
  const [selectedId, setSelectedId] = React.useState(gpsBillers[0]?.id);
  const [section, setSection] = React.useState("overview");
  const filtered = React.useMemo(
    () => (region === "Semua ULP" ? gpsBillers : gpsBillers.filter((biller) => biller.ulp === region)),
    [region],
  );
  const selected = gpsBillers.find((biller) => biller.id === selectedId) ?? filtered[0] ?? gpsBillers[0];
  const mapMarkers = React.useMemo(
    () =>
      filtered.map((biller) => ({
        id: biller.id,
        name: biller.name,
        lat: biller.lat,
        lng: biller.lng,
        status: biller.status,
        subtitle: `${biller.ulp} · ${biller.username}`,
      })),
    [filtered],
  );

  const unpaidCustomers = billings
    .filter((billing) => billing.status === "UNPAID")
    .slice(0, 5)
    .map((billing) => ({
      ...billing,
      customerRow: customers.find((customer) => customer.idpel === billing.idpel),
    }));

  const topBillers = [...billers].sort((a, b) => b.collectionRate - a.collectionRate).slice(0, 6);

  const quickNav = [
    { id: "overview", label: "Overview", icon: LayoutGrid },
    { id: "map", label: "Peta", icon: MapPinned },
    { id: "billman", label: "Billman", icon: Users },
    { id: "today", label: "Hari Ini", icon: TrendingUp },
  ];

  function goTo(id: string) {
    setSection(id);
    document.getElementById(id)?.scrollIntoView({ behavior: "smooth", block: "start" });
  }

  return (
    <div>
      <PageHeader
        eyebrow="OVERVIEW · SUPERVISOR"
        title="Operasional Wilayah Bandung"
        description="Fokus pada performa biller, progres PDIL, sebaran pelanggan, dan pekerjaan lapangan hari ini."
        icon={<Gauge className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><ShieldCheck className="h-3 w-3" /> Scope ULP</Badge>
            <Select value={region} onChange={(event) => setRegion(event.target.value)} className="h-9 w-[160px] text-xs">
              <option>Semua ULP</option>
              {regions.map((item) => <option key={item.region}>{item.region}</option>)}
            </Select>
            <DemoButton size="sm" variant="secondary" message="Rekap harian supervisor diekspor sebagai CSV simulasi." title="Export rekap">
              Export <ArrowUpRight className="h-3.5 w-3.5" />
            </DemoButton>
          </>
        }
      />

      <div className="mb-4 flex items-center gap-1.5 overflow-x-auto rounded-2xl border border-[color:var(--border)] bg-[var(--surface)]/70 p-1.5 shadow-sm backdrop-blur scroll-thin">
        {quickNav.map((item) => {
          const Icon = item.icon;
          return (
            <button key={item.id} type="button" onClick={() => goTo(item.id)} className={`inline-flex shrink-0 items-center gap-1.5 rounded-xl px-3 py-1.5 text-[10px] font-semibold transition ${section === item.id ? "bg-[var(--navy)] text-white shadow" : "text-[color:var(--muted)] hover:bg-[var(--primary-soft)] hover:text-[var(--primary-strong)]"}`}>
              <Icon className="h-3.5 w-3.5" /> {item.label}
            </button>
          );
        })}
      </div>

      <Stagger id="overview" className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-6">
        <StaggerItem><StatCard label="Pelanggan Wilayah" value={18420} icon={<Users className="h-4 w-4" />} delta={1.2} note="ULP Bandung" /></StaggerItem>
        <StaggerItem><StatCard label="Preventif" value={11240} icon={<ShieldCheck className="h-4 w-4" />} delta={2.1} note="61,0%" tone="green" /></StaggerItem>
        <StaggerItem><StatCard label="Korektif" value={4180} icon={<Target className="h-4 w-4" />} delta={0.8} note="22,7%" tone="amber" /></StaggerItem>
        <StaggerItem><StatCard label="Irisan" value={3000} icon={<MapPinned className="h-4 w-4" />} delta={-0.6} note="16,3%" tone="violet" /></StaggerItem>
        <StaggerItem><StatCard label="Lunas" value={15920} icon={<CheckCircle2 className="h-4 w-4" />} delta={3.4} note="86,4%" tone="green" /></StaggerItem>
        <StaggerItem><StatCard label="Belum Lunas" value={2500} icon={<AlertTriangle className="h-4 w-4" />} delta={-2.2} note="13,6%" tone="red" /></StaggerItem>
      </Stagger>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          id="map"
          title="Sebaran Pelanggan & Posisi Biller"
          description={`${filtered.length} biller dalam cakupan · peta demo OpenFreeMap`}
          className="xl:col-span-2"
          action={<Badge tone="info"><Navigation className="h-3 w-3" /> Live demo</Badge>}
        >
          <FieldMap
            markers={mapMarkers}
            selectedId={selected?.id}
            onSelect={setSelectedId}
            height={408}
          />
          <div className="mt-3 grid grid-cols-3 gap-2">
            <div className="rounded-lg border border-[color:var(--border)] bg-white/60 px-2.5 py-2 text-center">
              <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Online</p>
              <p className="mt-0.5 text-sm font-semibold text-[color:var(--success-strong)]">{gpsBillers.filter((item) => item.status === "ONLINE").length}</p>
            </div>
            <div className="rounded-lg border border-[color:var(--border)] bg-white/60 px-2.5 py-2 text-center">
              <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Mock GPS</p>
              <p className="mt-0.5 text-sm font-semibold text-[color:var(--danger-strong)]">{gpsBillers.filter((item) => item.mock).length}</p>
            </div>
            <div className="rounded-lg border border-[color:var(--border)] bg-white/60 px-2.5 py-2 text-center">
              <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Baterai rendah</p>
              <p className="mt-0.5 text-sm font-semibold text-[color:var(--warning-strong)]">{gpsBillers.filter((item) => item.battery < 35).length}</p>
            </div>
          </div>
        </SectionCard>

        <div className="space-y-4">
          <SectionCard title="Detail Biller Terpilih" description={selected?.ulp ?? "—"}>
            <div className="flex items-center gap-3">
              <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-[var(--navy)] to-[var(--navy-soft)] text-xs font-bold text-white">{selected?.name.slice(0, 1)}</div>
              <div className="min-w-0">
                <p className="truncate text-xs font-semibold text-[color:var(--text)]">{selected?.name}</p>
                <p className="text-[10px] text-[color:var(--muted-2)]">{selected?.username} · {selected?.status}</p>
              </div>
              <StatusBadge status={selected?.status ?? "OFFLINE"} className="ml-auto" />
            </div>
            <div className="mt-3 grid grid-cols-2 gap-2">
              {[
                { icon: Smartphone, label: "Provider", value: selected?.provider },
                { icon: BatteryMedium, label: "Baterai", value: `${selected?.battery}%` },
                { icon: MapPin, label: "Akurasi", value: `${selected?.accuracy} m` },
                { icon: Clock, label: "Terakhir", value: selected ? formatDate(selected.lastSeen) : "—" },
              ].map((item) => {
                const Icon = item.icon;
                return (
                  <div key={item.label} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-2.5 py-2">
                    <div className="flex items-center gap-1.5 text-[9px] font-semibold uppercase tracking-wide text-[color:var(--muted-2)]"><Icon className="h-3 w-3" /> {item.label}</div>
                    <p className="mt-0.5 truncate text-[11px] font-semibold text-[color:var(--text-soft)]">{item.value}</p>
                  </div>
                );
              })}
            </div>
            <div className="mt-2 rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-2.5 py-2">
              <p className="text-[9px] font-semibold uppercase tracking-wide text-[color:var(--muted-2)]">Alamat OSM</p>
              <p className="mt-0.5 text-[10px] leading-4 text-[color:var(--muted)]">{selected?.address}</p>
            </div>
            {selected?.mock ? (
              <div className="mt-2 flex items-center gap-1.5 rounded-lg border border-[color:var(--danger-border)] bg-[var(--danger-soft)] px-2.5 py-2 text-[10px] font-semibold text-[color:var(--danger-strong)]">
                <AlertTriangle className="h-3 w-3" /> Mock location terdeteksi
              </div>
            ) : null}
          </SectionCard>

          <SectionCard title="Progress Langkah PDIL" description="Akumulasi wilayah">
            <div className="space-y-2.5">
              {pdilSteps.map((step) => (
                <div key={step.label}>
                  <div className="mb-1 flex items-center justify-between text-[10px]">
                    <span className="font-semibold text-[color:var(--text-soft)]">{step.label}</span>
                    <span className="font-bold text-[color:var(--text-soft)]">{step.value}%</span>
                  </div>
                  <Progress value={step.value} tone={step.tone} className="h-1.5" />
                </div>
              ))}
            </div>
          </SectionCard>
        </div>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard
          id="billman"
          title="Performa Billman"
          description="Top 6 collection rate wilayah"
          className="xl:col-span-2"
          action={<Button asChild variant="ghost" size="sm"><a href="/billers">Detail <ArrowUpRight className="h-3.5 w-3.5" /></a></Button>}
        >
          <div className="overflow-hidden rounded-xl border border-[color:var(--border)]">
            <table className="w-full text-left">
              <thead className="bg-[var(--surface-soft)] text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">
                <tr>
                  <th className="px-3 py-2">Biller</th>
                  <th className="hidden px-3 py-2 sm:table-cell">ULP</th>
                  <th className="px-3 py-2">Lunas</th>
                  <th className="px-3 py-2">Collection</th>
                  <th className="px-3 py-2">Status</th>
                </tr>
              </thead>
              <tbody>
                {topBillers.map((biller) => (
                  <tr key={biller.id} className="border-t border-[color:var(--border-soft)] text-xs text-[color:var(--text-soft)]">
                    <td className="px-3 py-2.5">
                      <div className="flex items-center gap-2">
                        <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[9px] font-bold text-[color:var(--primary-strong)]">{biller.name.slice(0, 1)}</span>
                        <div>
                          <p className="font-semibold text-[color:var(--text-soft)]">{biller.name}</p>
                          <p className="text-[9px] text-[color:var(--muted-2)]">{biller.username}</p>
                        </div>
                      </div>
                    </td>
                    <td className="hidden px-3 py-2.5 text-[10px] sm:table-cell">{biller.ulp}</td>
                    <td className="px-3 py-2.5 font-semibold">{formatNumber(biller.paid)}</td>
                    <td className="px-3 py-2.5">
                      <div className="flex items-center gap-2">
                        <Progress value={biller.collectionRate} tone={biller.collectionRate > 85 ? "green" : "amber"} className="h-1.5 w-16" />
                        <span className="text-[10px] font-semibold">{biller.collectionRate}%</span>
                      </div>
                    </td>
                    <td className="px-3 py-2.5"><StatusBadge status={biller.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </SectionCard>

        <SectionCard id="today" title="Rekap Pekerjaan Hari Ini" description="Ringkasan aktivitas lapangan">
          <div className="grid grid-cols-2 gap-2">
            {[
              { label: "Kunjungan", value: 284, note: "+12 dari kemarin", tone: "bg-[var(--primary-soft)] text-[color:var(--primary-strong)]" },
              { label: "Tagihan tertagih", value: 176, note: "62% target harian", tone: "bg-[var(--success-soft)] text-[color:var(--success-strong)]" },
              { label: "Pembayaran", value: 164, note: "Rp 24,8 jt", tone: "bg-[var(--violet-soft)] text-[color:var(--violet-strong)]" },
              { label: "Kendala", value: 9, note: "3 mock GPS", tone: "bg-[var(--warning-soft)] text-[color:var(--warning-strong)]" },
            ].map((item) => (
              <div key={item.label} className={`rounded-xl px-3 py-2.5 ${item.tone}`}>
                <p className="text-[9px] font-bold uppercase tracking-wide">{item.label}</p>
                <p className="mt-0.5 text-lg font-semibold tabular-nums">{item.value}</p>
                <p className="text-[9px]">{item.note}</p>
              </div>
            ))}
          </div>
          <div className="mt-3 space-y-1">
            {activity.slice(0, 4).map((item) => (
              <div key={item.id} className="flex items-start gap-2 rounded-lg px-1.5 py-1.5">
                <span className={`mt-1 h-1.5 w-1.5 rounded-full ${item.tone === "emerald" ? "bg-[var(--success)]" : item.tone === "amber" ? "bg-[var(--warning)]" : item.tone === "red" ? "bg-[var(--danger)]" : "bg-[var(--primary)]"}`} />
                <div className="min-w-0 flex-1">
                  <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{item.title}</p>
                  <p className="text-[9px] text-[color:var(--muted-2)]">{item.time}</p>
                </div>
              </div>
            ))}
          </div>
        </SectionCard>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-3">
        <SectionCard title="Pelanggan Bermasalah" description="Belum lunas · prioritas kunjungan" className="xl:col-span-2">
          <div className="overflow-hidden rounded-xl border border-[color:var(--border)]">
            <table className="w-full text-left">
              <thead className="bg-[var(--surface-soft)] text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">
                <tr>
                  <th className="px-3 py-2">Pelanggan</th>
                  <th className="hidden px-3 py-2 sm:table-cell">Kategori</th>
                  <th className="px-3 py-2">Tagihan</th>
                  <th className="px-3 py-2">Biller</th>
                  <th className="px-3 py-2">Status</th>
                </tr>
              </thead>
              <tbody>
                {unpaidCustomers.map((billing) => (
                  <tr key={billing.id} className="border-t border-[color:var(--border-soft)] text-xs text-[color:var(--text-soft)]">
                    <td className="px-3 py-2.5">
                      <p className="font-semibold text-[color:var(--text-soft)]">{billing.customer}</p>
                      <p className="text-[9px] text-[color:var(--muted-2)]">{billing.idpel}</p>
                    </td>
                    <td className="hidden px-3 py-2.5 sm:table-cell"><Badge tone="neutral">{billing.category}</Badge></td>
                    <td className="px-3 py-2.5 font-semibold">{formatNumber(billing.amount)}</td>
                    <td className="px-3 py-2.5 text-[10px]">{billing.biller}</td>
                    <td className="px-3 py-2.5"><StatusBadge status={billing.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </SectionCard>

        <SectionCard title="Status Tim Lapangan" description="Kehadiran dan perangkat">
          <div className="space-y-2">
            {gpsBillers.slice(0, 5).map((biller) => (
              <div key={biller.id} className="flex items-center gap-2.5 rounded-lg border border-[color:var(--border-soft)] bg-white/60 px-2.5 py-2">
                <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[9px] font-bold text-[color:var(--primary-strong)]">{biller.name.slice(0, 1)}</span>
                <div className="min-w-0 flex-1">
                  <p className="truncate text-[10px] font-semibold text-[color:var(--text-soft)]">{biller.name}</p>
                  <p className="text-[9px] text-[color:var(--muted-2)]">{biller.provider} · {biller.battery}%</p>
                </div>
                <StatusBadge status={biller.status} />
              </div>
            ))}
          </div>
          <div className="mt-3 flex items-center gap-2 rounded-lg border border-[color:var(--border)] bg-[var(--surface-soft)] px-2.5 py-2 text-[9px] text-[color:var(--muted)]">
            <TrendingUp className="h-3 w-3 text-[color:var(--success)]" /> 8 dari 12 biller aktif dalam 10 menit terakhir.
          </div>
        </SectionCard>
      </div>
    </div>
  );
}
