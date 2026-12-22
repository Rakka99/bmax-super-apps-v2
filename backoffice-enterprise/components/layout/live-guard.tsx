"use client";

import { ServerOff, Settings2, ArrowRight } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { useMode } from "./mode-provider";

export function LiveGuard({ children }: { children: React.ReactNode }) {
  const { mode, setMode } = useMode();
  if (mode === "demo") return <>{children}</>;

  return (
    <div className="mx-auto flex min-h-[62vh] max-w-3xl items-center justify-center">
      <div className="glass-card w-full rounded-2xl p-8 text-center">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl border border-[color:var(--danger-border)] bg-[var(--danger-soft)] text-[color:var(--danger-strong)]">
          <ServerOff className="h-8 w-8" />
        </div>
        <Badge tone="danger" className="mt-4">LIVE • DISCONNECTED</Badge>
        <h2 className="mt-3 text-xl font-semibold tracking-tight text-[color:var(--text)]">Live mode belum dikonfigurasi</h2>
        <p className="mx-auto mt-2 max-w-lg text-sm leading-relaxed text-[color:var(--muted)]">
          Prototype ini tidak terhubung ke Supabase, VPS, Docker, atau API Pitucode produksi. Tidak ada data simulasi yang
          ditampilkan sebagai data live. Untuk mengaktifkan live mode, konfigurasikan backend dan otorisasi terlebih dahulu.
        </p>
        <div className="mx-auto mt-5 grid max-w-md gap-2 text-left text-xs text-[color:var(--muted)]">
          <div className="flex items-center gap-2 rounded-lg border border-[color:var(--border)] bg-white/70 px-3 py-2">
            <Settings2 className="h-3.5 w-3.5 text-[color:var(--primary)]" />
            Live adapter tersedia sebagai stub arsitektur, belum diaktifkan.
          </div>
          <div className="flex items-center gap-2 rounded-lg border border-[color:var(--border)] bg-white/70 px-3 py-2">
            <ServerOff className="h-3.5 w-3.5 text-[color:var(--danger)]" />
            Koneksi backend: tidak ada.
          </div>
        </div>
        <div className="mt-6 flex flex-wrap items-center justify-center gap-2">
          <Button onClick={() => setMode("demo")}>
            Kembali ke Demo Mode <ArrowRight className="h-4 w-4" />
          </Button>
          <Button variant="secondary" disabled>
            Buka konfigurasi Live
          </Button>
        </div>
      </div>
    </div>
  );
}
