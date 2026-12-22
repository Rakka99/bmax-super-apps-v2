import Link from "next/link";
import { ShieldX } from "lucide-react";
import { getSession } from "@/lib/session";
import { roleHome } from "@/lib/nav";
import { Button } from "@/components/ui/button";

export default async function ForbiddenPage() {
  const session = await getSession();

  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="glass-card w-full max-w-lg rounded-2xl p-8 text-center">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl border border-[color:var(--danger-border)] bg-[var(--danger-soft)] text-[color:var(--danger-strong)]">
          <ShieldX className="h-8 w-8" />
        </div>
        <p className="mt-4 text-[10px] font-bold uppercase tracking-[0.2em] text-[color:var(--danger-strong)]">403 · Akses ditolak</p>
        <h1 className="mt-2 text-xl font-semibold tracking-tight text-[color:var(--text)]">Role Anda tidak memiliki izin</h1>
        <p className="mt-2 text-sm leading-relaxed text-[color:var(--muted)]">
          Halaman ini dibatasi untuk role tertentu. Otorisasi diperiksa di server, bukan hanya menyembunyikan menu.
        </p>
        <div className="mt-6 flex flex-wrap justify-center gap-2">
          <Button asChild>
            <Link href={session ? roleHome(session.role) : "/login"}>Kembali ke dashboard</Link>
          </Button>
          <Button asChild variant="secondary">
            <Link href="/login">Ganti akun demo</Link>
          </Button>
        </div>
      </div>
    </main>
  );
}
