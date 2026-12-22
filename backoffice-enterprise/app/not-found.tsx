import Link from "next/link";
import { Compass } from "lucide-react";
import { Button } from "@/components/ui/button";

export default function NotFound() {
  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="glass-card w-full max-w-lg rounded-2xl p-8 text-center">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl border border-[color:var(--primary-border)] bg-[var(--primary-soft)] text-[color:var(--primary)]">
          <Compass className="h-8 w-8" />
        </div>
        <p className="mt-4 text-[10px] font-bold uppercase tracking-[0.2em] text-[color:var(--primary)]">404 · Tidak ditemukan</p>
        <h1 className="mt-2 text-xl font-semibold tracking-tight text-[color:var(--text)]">Halaman tidak tersedia</h1>
        <p className="mt-2 text-sm leading-relaxed text-[color:var(--muted)]">Route yang Anda buka tidak ada pada prototype Enterprise Control Center.</p>
        <Button asChild className="mt-6"><Link href="/dashboard-admin">Kembali ke dashboard</Link></Button>
      </div>
    </main>
  );
}
