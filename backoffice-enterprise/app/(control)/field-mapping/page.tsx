"use client";

import * as React from "react";
import {
  BatteryMedium,
  CalendarDays,
  Clock,
  Download,
  MapPin,
  MapPinned,
  Navigation,
  Radar,
  ShieldAlert,
  Smartphone,
} from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { FieldMap } from "@/components/maps/field-map";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Input, Select } from "@/components/ui/input";
import { Button } from "@/components/ui/button";
import { Progress } from "@/components/ui/progress";
import { DemoButton } from "@/components/demo-button";
import { useSession } from "@/components/layout/session-provider";
import { gpsBillers, gpsRoute, regions } from "@/lib/demo-data";
import { scopeByUlp } from "@/lib/scope";
import { formatDateTime, formatTime } from "@/lib/format";

export default function FieldMappingPage() {
  const session = useSession();
  const scoped = React.useMemo(() => scopeByUlp(gpsBillers, session), [session]);
  const [region, setRegion] = React.useState("Semua ULP");
  const [selectedId, setSelectedId] = React.useState(scoped[0]?.id);
  const [historyId, setHistoryId] = React.useState(scoped[0]?.id);
  const filtered = React.useMemo(
    () => (region === "Semua ULP" ? scoped : scoped.filter((biller) => biller.ulp === region)),
    [region, scoped],
  );
  const selected = scoped.find((biller) => biller.id === selectedId) ?? filtered[0] ?? scoped[0];
  const historyBiller = scoped.find((biller) => biller.id === historyId) ?? scoped[0];
  const liveMarkers = React.useMemo(
    () =>
      filtered.map((biller) => ({
        id: biller.id,
        name: biller.name,
        lat: biller.lat,
        lng: biller.lng,
        status: biller.status,
        subtitle: `${biller.ulp} · ${biller.provider} · ${biller.battery}%`,
      })),
    [filtered],
  );

  React.useEffect(() => {
    if (filtered.length && !filtered.some((biller) => biller.id === selectedId)) setSelectedId(filtered[0]?.id);
  }, [filtered, selectedId]);

  return (
    <div>
      <PageHeader
        eyebrow="OPERATIONAL · GPS & MAPPING"
        title="Mapping Lapangan"
        description="Peta live posisi biller, riwayat lokasi 30 hari, provider, baterai, mock GPS, izin background, dan alamat OSM. Semua koordinat adalah simulasi."
        icon={<MapPinned className="h-5 w-5" />}
        actions={
          <>
            <Badge tone="success"><ShieldCheckIcon /> {session.role === "ADMIN" ? "Semua ULP" : session.ulp}</Badge>
            <DemoButton variant="secondary" size="sm" message="Export riwayat GPS demo disiapkan sebagai CSV simulasi." title="Export GPS"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Biller Online" value={scoped.filter((item) => item.status === "ONLINE").length} icon={<Navigation className="h-4 w-4" />} note={`${scoped.length} dalam cakupan`} tone="green" />
        <StatCard label="GPS Aktif" value={scoped.length} icon={<Radar className="h-4 w-4" />} note="Lokasi terakhir tersedia" tone="cyan" />
        <StatCard label="Mock Terdeteksi" value={scoped.filter((item) => item.mock).length} icon={<ShieldAlert className="h-4 w-4" />} note="Perlu verifikasi" tone="red" />
        <StatCard label="Baterai Rendah" value={scoped.filter((item) => item.battery < 35).length} icon={<BatteryMedium className="h-4 w-4" />} note="< 35%" tone="amber" />
      </div>

      <SectionCard className="mt-4" title="Monitoring GPS" description="Live position dan riwayat pergerakan biller" noPadding contentClassName="p-4">
        <Tabs defaultValue="live">
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <TabsList>
              <TabsTrigger value="live"><MapPin className="h-3.5 w-3.5" /> Peta Live</TabsTrigger>
              <TabsTrigger value="history"><CalendarDays className="h-3.5 w-3.5" /> Riwayat Lokasi</TabsTrigger>
            </TabsList>
            <Select value={region} onChange={(event) => setRegion(event.target.value)} className="h-8 w-[160px] text-[10px]">
              <option>Semua ULP</option>
              {regions.map((item) => <option key={item.region}>{item.region}</option>)}
            </Select>
          </div>

          <TabsContent value="live">
            <div className="grid gap-3 xl:grid-cols-[1fr_320px]">
              <FieldMap
                markers={liveMarkers}
                selectedId={selected?.id}
                onSelect={setSelectedId}
                height={460}
              />
              <div className="space-y-2">
                <div className="rounded-xl border border-[color:var(--border)] bg-white/70 p-3">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <p className="text-xs font-semibold text-[color:var(--text)]">{selected?.name}</p>
                      <p className="text-[10px] text-[color:var(--muted-2)]">{selected?.username} · {selected?.ulp}</p>
                    </div>
                    <StatusBadge status={selected?.status ?? "OFFLINE"} />
                  </div>
                  <div className="mt-2 grid grid-cols-2 gap-2">
                    {[
                      { icon: Smartphone, label: "Provider", value: selected?.provider },
                      { icon: BatteryMedium, label: "Baterai", value: `${selected?.battery}%` },
                      { icon: MapPin, label: "Akurasi", value: `${selected?.accuracy} m` },
                      { icon: Clock, label: "Terakhir", value: selected ? formatTime(selected.lastSeen) : "—" },
                    ].map((item) => {
                      const Icon = item.icon;
                      return (
                        <div key={item.label} className="rounded-lg bg-[var(--surface-soft)] px-2 py-1.5">
                          <p className="flex items-center gap-1 text-[9px] font-semibold uppercase tracking-wide text-[color:var(--muted-2)]"><Icon className="h-3 w-3" /> {item.label}</p>
                          <p className="mt-0.5 text-[10px] font-semibold text-[color:var(--text-soft)]">{item.value}</p>
                        </div>
                      );
                    })}
                  </div>
                  <div className="mt-2 rounded-lg bg-[var(--surface-soft)] px-2 py-1.5">
                    <p className="text-[9px] font-semibold uppercase tracking-wide text-[color:var(--muted-2)]">Alamat OSM</p>
                    <p className="mt-0.5 text-[10px] leading-4 text-[color:var(--muted)]">{selected?.address}</p>
                  </div>
                  <div className="mt-2 flex items-center gap-1.5">
                    <Badge tone={selected?.backgroundPermission === "Selalu" ? "success" : "warning"}>Background: {selected?.backgroundPermission}</Badge>
                    {selected?.mock ? <Badge tone="danger">Mock GPS</Badge> : <Badge tone="success">GPS valid</Badge>}
                  </div>
                </div>

                <div className="max-h-[250px] space-y-1 overflow-y-auto rounded-xl border border-[color:var(--border)] bg-white/60 p-1.5 scroll-thin">
                  {filtered.map((biller) => (
                    <button key={biller.id} type="button" onClick={() => setSelectedId(biller.id)} className={`flex w-full items-center gap-2 rounded-lg px-2 py-1.5 text-left transition ${biller.id === selected?.id ? "bg-[var(--primary-soft)]" : "hover:bg-[var(--surface-soft)]"}`}>
                      <span className={`h-1.5 w-1.5 rounded-full ${biller.status === "ONLINE" ? "bg-[var(--success)]" : biller.status === "IDLE" ? "bg-[var(--warning)]" : "bg-[var(--muted-2)]"}`} />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-[10px] font-semibold text-[color:var(--text-soft)]">{biller.name}</span>
                        <span className="block text-[9px] text-[color:var(--muted-2)]">{biller.ulp} · {biller.battery}%</span>
                      </span>
                      {biller.mock ? <ShieldAlert className="h-3 w-3 text-[color:var(--danger)]" /> : null}
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </TabsContent>

          <TabsContent value="history">
            <div className="grid gap-3 xl:grid-cols-[1fr_340px]">
              <FieldMap
                markers={historyBiller ? [{ id: historyBiller.id, name: historyBiller.name, lat: historyBiller.lat, lng: historyBiller.lng, status: historyBiller.status, subtitle: `Riwayat 30 hari · ${historyBiller.ulp}` }] : []}
                route={gpsRoute}
                selectedId={historyBiller?.id}
                height={460}
              />
              <div className="space-y-2">
                <div className="rounded-xl border border-[color:var(--border)] bg-white/70 p-3">
                  <p className="text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Filter riwayat</p>
                  <div className="mt-2 space-y-2">
                    <Select value={historyId} onChange={(event) => setHistoryId(event.target.value)} className="h-8 text-[10px]">
                      {scoped.map((biller) => <option key={biller.id} value={biller.id}>{biller.name} · {biller.ulp}</option>)}
                    </Select>
                    <div className="grid grid-cols-2 gap-2">
                      <Input type="date" defaultValue="2026-11-07" className="h-8 text-[10px]" />
                      <Input type="date" defaultValue="2026-12-06" className="h-8 text-[10px]" />
                    </div>
                    <Button size="sm" className="w-full" onClick={() => undefined}><CalendarDays className="h-3.5 w-3.5" /> Terapkan filter demo</Button>
                  </div>
                </div>
                <div className="grid grid-cols-3 gap-2">
                  {[
                    ["Titik", "284"],
                    ["Jarak", "18,4 km"],
                    ["Durasi", "6j 12m"],
                  ].map(([label, value]) => (
                    <div key={label} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-2 py-2 text-center">
                      <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">{label}</p>
                      <p className="mt-0.5 text-[11px] font-semibold text-[color:var(--text-soft)]">{value}</p>
                    </div>
                  ))}
                </div>
                <div className="max-h-[260px] space-y-1 overflow-y-auto rounded-xl border border-[color:var(--border)] bg-white/60 p-2 scroll-thin">
                  <p className="px-1 text-[10px] font-bold uppercase tracking-wide text-[color:var(--muted-2)]">Timeline perjalanan</p>
                  {gpsRoute.slice().reverse().slice(0, 8).map((point, index) => (
                    <div key={`${point.time}-${index}`} className="flex items-start gap-2 rounded-lg px-1.5 py-1.5 hover:bg-[var(--surface-soft)]">
                      <span className="mt-1 h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--primary)]" />
                      <div className="min-w-0 flex-1">
                        <p className="text-[10px] font-semibold text-[color:var(--text-soft)]">{formatTime(point.time)} WIB</p>
                        <p className="truncate text-[9px] text-[color:var(--muted-2)]">{point.lat.toFixed(5)}, {point.lng.toFixed(5)}</p>
                      </div>
                    </div>
                  ))}
                </div>
                <p className="text-[9px] leading-4 text-[color:var(--muted-3)]">Riwayat demo dibatasi 30 hari. Tidak ada lokasi perangkat nyata yang diambil atau disimpan.</p>
              </div>
            </div>
          </TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
        <SectionCard title="Provider Distribution" description="Biller aktif">
          <div className="space-y-2">
            {["Telkomsel", "Indosat", "XL", "Tri"].map((provider) => {
              const count = scoped.filter((item) => item.provider === provider).length;
              return (
                <div key={provider}>
                  <div className="mb-1 flex justify-between text-[10px]"><span className="font-semibold text-[color:var(--text-soft)]">{provider}</span><span className="text-[color:var(--muted-2)]">{count} biller</span></div>
                  <Progress value={(count / Math.max(1, scoped.length)) * 100} tone={provider === "Telkomsel" ? "blue" : provider === "Indosat" ? "violet" : provider === "XL" ? "amber" : "green"} className="h-1.5" />
                </div>
              );
            })}
          </div>
        </SectionCard>
        <SectionCard title="Kualitas GPS" description="Snapshot demo">
          <div className="grid grid-cols-2 gap-2">
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Akurasi rata-rata</p><p className="text-sm font-semibold text-[color:var(--text-soft)]">14 m</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Izin selalu</p><p className="text-sm font-semibold text-[color:var(--success-strong)]">{scoped.filter((item) => item.backgroundPermission === "Selalu").length}</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Izin terbatas</p><p className="text-sm font-semibold text-[color:var(--warning-strong)]">{scoped.filter((item) => item.backgroundPermission === "Terbatas").length}</p></div>
            <div className="rounded-lg bg-[var(--surface-soft)] px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">Stale &gt; 10m</p><p className="text-sm font-semibold text-[color:var(--danger-strong)]">{scoped.filter((item) => item.status === "OFFLINE").length}</p></div>
          </div>
        </SectionCard>
        <SectionCard title="Catatan Lapangan" description="Validasi GPS">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• Mock GPS perlu verifikasi manual oleh supervisor.</li>
            <li>• Izin background “Terbatas” dapat menyebabkan titik stale.</li>
            <li>• Alamat OSM hanya pelengkap; koordinat tetap acuan utama.</li>
          </ul>
        </SectionCard>
      </div>

      <p className="mt-4 text-center text-[9px] text-[color:var(--muted-3)]">Terakhir diperbarui {formatDateTime(new Date(Date.now() - 120000))} · demo</p>
    </div>
  );
}

function ShieldCheckIcon() {
  return <span className="h-3 w-3 rounded-full bg-current" />;
}
