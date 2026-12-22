"use client";

import * as React from "react";
import { Bell, Database, LockKeyhole, Save, Settings, ShieldCheck, SlidersHorizontal, WifiOff } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Field, Input, Label, Select } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { ConfirmAction } from "@/components/confirm-action";
import { useToast } from "@/components/ui/toast";
import { ThemeCards } from "@/components/theme-switcher";

export default function SettingsPage() {
  const toast = useToast();
  const [autoRetry, setAutoRetry] = React.useState(true);
  const [circuitBreaker, setCircuitBreaker] = React.useState(true);
  const [emailAlert, setEmailAlert] = React.useState(true);
  const [criticalOnly, setCriticalOnly] = React.useState(false);
  const [maintenance, setMaintenance] = React.useState(false);

  function save(section: string) {
    toast({ title: `Pengaturan ${section} disimpan (demo)`, description: "Perubahan hanya ada di state browser. Tidak ada konfigurasi produksi yang diubah.", tone: "success" });
  }

  return (
    <div>
      <PageHeader
        eyebrow="ADMINISTRATION · SETTINGS"
        title="Pengaturan Sistem"
        description="Konfigurasi operasional, sinkronisasi, monitoring, dan keamanan. Semua perubahan pada prototype bersifat lokal."
        icon={<Settings className="h-5 w-5" />}
        actions={<Badge tone="info"><ShieldCheck className="h-3 w-3" /> Admin only</Badge>}
      />

      <SectionCard title="Konfigurasi" description="Pengaturan demo per kategori" noPadding contentClassName="p-4">
        <Tabs defaultValue="general">
          <TabsList>
            <TabsTrigger value="general"><SlidersHorizontal className="h-3.5 w-3.5" /> Umum</TabsTrigger>
            <TabsTrigger value="sync"><Database className="h-3.5 w-3.5" /> Sinkronisasi</TabsTrigger>
            <TabsTrigger value="monitoring"><Bell className="h-3.5 w-3.5" /> Monitoring</TabsTrigger>
            <TabsTrigger value="security"><LockKeyhole className="h-3.5 w-3.5" /> Keamanan</TabsTrigger>
          </TabsList>

          <TabsContent value="general">
            <div className="mb-4 rounded-xl border border-[var(--border)] bg-[var(--surface-soft)] p-3.5">
              <p className="text-[10px] font-bold uppercase tracking-[0.12em] text-[var(--muted-2)]">Tema visual</p>
              <p className="mt-1 text-[10px] leading-4 text-[var(--muted)]">Pilih V63 Warm Burgundy, V64 Violet Light, atau Electric Blue. Preferensi tersimpan lokal.</p>
              <div className="mt-3"><ThemeCards /></div>
            </div>
            <div className="grid gap-3 sm:grid-cols-2">
              <Field><Label>Nama aplikasi</Label><Input defaultValue="BMAX SuperApps — Enterprise Control Center" /></Field>
              <Field><Label>Periode billing aktif</Label><Select defaultValue="202612"><option value="202612">Desember 2026</option><option value="202611">November 2026</option></Select></Field>
              <Field><Label>Zona waktu</Label><Select defaultValue="Asia/Jakarta"><option>Asia/Jakarta</option><option>Asia/Makassar</option><option>Asia/Jayapura</option></Select></Field>
              <Field><Label>Format mata uang</Label><Select defaultValue="IDR"><option>IDR</option><option>USD</option></Select></Field>
            </div>
            <div className="mt-3 flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-[var(--surface-soft)] px-3 py-2.5">
              <div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">Maintenance mode</p><p className="text-[9px] text-[color:var(--muted-2)]">Hanya UI demo; tidak memblokir pengguna nyata.</p></div>
              <Switch checked={maintenance} onCheckedChange={(value) => { setMaintenance(value); toast({ title: `Maintenance mode ${value ? "aktif" : "nonaktif"}`, description: "Status demo, tidak mengubah aplikasi produksi.", tone: value ? "warning" : "info" }); }} />
            </div>
            <div className="mt-3 flex justify-end"><Button onClick={() => save("umum")}><Save className="h-4 w-4" /> Simpan</Button></div>
          </TabsContent>

          <TabsContent value="sync">
            <div className="grid gap-3 sm:grid-cols-2">
              <Field><Label>Concurrency</Label><Input type="number" defaultValue={4} min={1} max={8} /></Field>
              <Field><Label>Rate limit (req/detik)</Label><Input type="number" defaultValue={8} min={1} max={20} /></Field>
              <Field><Label>Request timeout (ms)</Label><Input type="number" defaultValue={30000} /></Field>
              <Field><Label>Max attempts</Label><Input type="number" defaultValue={5} min={1} max={10} /></Field>
            </div>
            <div className="mt-3 space-y-2">
              <div className="flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-white/60 px-3 py-2.5"><div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">Auto retry</p><p className="text-[9px] text-[color:var(--muted-2)]">Retry otomatis dengan exponential backoff.</p></div><Switch checked={autoRetry} onCheckedChange={setAutoRetry} /></div>
              <div className="flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-white/60 px-3 py-2.5"><div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">Circuit breaker</p><p className="text-[9px] text-[color:var(--muted-2)]">Berhenti saat error rate &gt; 10%.</p></div><Switch checked={circuitBreaker} onCheckedChange={setCircuitBreaker} /></div>
            </div>
            <div className="mt-3 flex justify-end"><Button onClick={() => save("sinkronisasi")}><Save className="h-4 w-4" /> Simpan</Button></div>
          </TabsContent>

          <TabsContent value="monitoring">
            <div className="grid gap-3 sm:grid-cols-3">
              <Field><Label>CPU warning (%)</Label><Input type="number" defaultValue={80} /></Field>
              <Field><Label>RAM warning (%)</Label><Input type="number" defaultValue={85} /></Field>
              <Field><Label>Disk warning (%)</Label><Input type="number" defaultValue={80} /></Field>
            </div>
            <div className="mt-3 space-y-2">
              <div className="flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-white/60 px-3 py-2.5"><div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">Email alert</p><p className="text-[9px] text-[color:var(--muted-2)]">Kirim notifikasi ke admin@bmax.id (demo).</p></div><Switch checked={emailAlert} onCheckedChange={setEmailAlert} /></div>
              <div className="flex items-center justify-between rounded-xl border border-[color:var(--border)] bg-white/60 px-3 py-2.5"><div><p className="text-[10px] font-semibold text-[color:var(--text-soft)]">Critical only</p><p className="text-[9px] text-[color:var(--muted-2)]">Hanya alert CRITICAL yang ditampilkan.</p></div><Switch checked={criticalOnly} onCheckedChange={setCriticalOnly} /></div>
            </div>
            <div className="mt-3 flex justify-end"><Button onClick={() => save("monitoring")}><Save className="h-4 w-4" /> Simpan</Button></div>
          </TabsContent>

          <TabsContent value="security">
            <div className="grid gap-3 sm:grid-cols-2">
              <Field><Label>Session timeout (jam)</Label><Input type="number" defaultValue={8} /></Field>
              <Field><Label>Minimum role untuk aksi kritikal</Label><Select defaultValue="ADMIN"><option>ADMIN</option><option>SUPERVISOR</option></Select></Field>
            </div>
            <div className="mt-3 rounded-xl border border-[color:var(--warning-border)] bg-[var(--warning-soft)] px-3 py-2.5">
              <p className="flex items-center gap-1.5 text-[10px] font-semibold text-[color:var(--warning-strong)]"><WifiOff className="h-3.5 w-3.5" /> Live mode belum tersedia</p>
              <p className="mt-1 text-[9px] leading-4 text-[color:var(--muted-2)]">Service role key tidak boleh diletakkan di frontend. Live adapter harus berjalan di server dengan RLS dan otorisasi.</p>
              <Button variant="secondary" size="sm" className="mt-2" disabled>Konfigurasi Live</Button>
            </div>
            <div className="mt-3 flex items-center justify-between">
              <ConfirmAction label="Reset demo" title="Reset state demo" description="Semua perubahan lokal pada browser akan dikembalikan ke data awal." message="State demo direset. Tidak ada data produksi yang terpengaruh." confirmLabel="Reset simulasi" variant="danger" tone="danger" />
              <Button onClick={() => save("keamanan")}><Save className="h-4 w-4" /> Simpan</Button>
            </div>
          </TabsContent>
        </Tabs>
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-3">
        <SectionCard title="Environment" description="Prototype">
          <div className="space-y-1.5 text-[10px] text-[color:var(--muted)]">
            <div className="flex justify-between"><span>Mode</span><Badge tone="info">DEMO</Badge></div>
            <div className="flex justify-between"><span>App version</span><span className="font-semibold text-[color:var(--text-soft)]">0.1.0</span></div>
            <div className="flex justify-between"><span>Next.js</span><span className="font-semibold text-[color:var(--text-soft)]">16.4.6</span></div>
            <div className="flex justify-between"><span>Data source</span><span className="font-semibold text-[color:var(--text-soft)]">Local generator</span></div>
          </div>
        </SectionCard>
        <SectionCard title="Database" description="Tidak terhubung">
          <div className="flex items-center gap-2 rounded-lg border border-[color:var(--warning-border)] bg-[var(--warning-soft)] px-3 py-2 text-[10px] text-[color:var(--warning-strong)]"><Database className="h-3.5 w-3.5" /> Supabase production disconnected</div>
          <p className="mt-2 text-[9px] leading-4 text-[color:var(--muted-2)]">Live mode tidak menampilkan fallback data demo. Jika backend tidak tersedia, status menjadi DISCONNECTED.</p>
        </SectionCard>
        <SectionCard title="Keamanan" description="Guardrail">
          <div className="flex items-center gap-2 rounded-lg border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2 text-[10px] text-[color:var(--success-strong)]"><ShieldCheck className="h-3.5 w-3.5" /> RBAC server-side aktif</div>
          <p className="mt-2 text-[9px] leading-4 text-[color:var(--muted-2)]">Session HttpOnly + HMAC. Aksi sensitif membutuhkan konfirmasi dan audit.</p>
        </SectionCard>
      </div>
    </div>
  );
}
