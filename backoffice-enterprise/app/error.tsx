"use client";

import { AlertTriangle, RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";

export default function ErrorBoundary({ error, reset }: { error: Error & { digest?: string }; reset: () => void }) {
  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="glass-card w-full max-w-lg rounded-2xl p-8 text-center">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl border border-[color:var(--danger-border)] bg-[var(--danger-soft)] text-[color:var(--danger-strong)]">
          <AlertTriangle className="h-8 w-8" />
        </div>
        <p className="mt-4 text-[10px] font-bold uppercase tracking-[0.2em] text-[color:var(--danger-strong)]">Runtime error</p>
        <h1 className="mt-2 text-xl font-semibold tracking-tight text-[color:var(--text)]">Terjadi kesalahan pada halaman</h1>
        <p className="mt-2 text-sm leading-relaxed text-[color:var(--muted)]">{error.message || "Silakan muat ulang halaman demo."}</p>
        <Button className="mt-6" onClick={reset}><RefreshCw className="h-4 w-4" /> Coba lagi</Button>
      </div>
    </main>
  );
}
