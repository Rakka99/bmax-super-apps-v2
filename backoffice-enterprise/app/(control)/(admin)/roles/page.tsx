"use client";

import * as React from "react";
import { Check, KeyRound, Lock, Minus, Save, ShieldCheck, UserCog, Users } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DemoButton } from "@/components/demo-button";
import { navGroups } from "@/lib/nav";
import type { Role } from "@/lib/types";

const moduleAccess: Record<string, Record<Role, boolean>> = {};
for (const group of navGroups) {
  for (const item of group.items) {
    moduleAccess[item.label] = {
      ADMIN: item.roles.includes("ADMIN"),
      SUPERVISOR: item.roles.includes("SUPERVISOR"),
      BILLER: item.roles.includes("BILLER"),
    };
  }
}

const roleCards: { role: Role; icon: typeof ShieldCheck; tone: string; description: string }[] = [
  { role: "ADMIN", icon: ShieldCheck, tone: "from-[var(--primary)] to-[var(--cyan)]", description: "Akses penuh ke seluruh modul operasional, data, infrastruktur, dan administrasi." },
  { role: "SUPERVISOR", icon: UserCog, tone: "from-[var(--success)] to-[var(--success-bright)]", description: "Fokus wilayah kerja, performa biller, laporan, dan analytics operasional." },
  { role: "BILLER", icon: Users, tone: "from-[var(--violet)] to-[var(--violet-bright)]", description: "Workspace lapangan: pelanggan, tagihan, mapping, dan invoice." },
];

export default function RolesPage() {
  return (
    <div>
      <PageHeader
        eyebrow="ADMINISTRATION · RBAC"
        title="Role & Permission"
        description="Matriks akses role Admin, Supervisor, dan Biller. Otorisasi sebenarnya diperiksa di server layout dan guard, bukan hanya menyembunyikan menu."
        icon={<KeyRound className="h-5 w-5" />}
        actions={<DemoButton size="sm" message="Perubahan role demo tidak memengaruhi akun atau policy produksi." title="Simpan role"><Save className="h-3.5 w-3.5" /> Simpan perubahan</DemoButton>}
      />

      <div className="grid gap-3 sm:grid-cols-3">
        {roleCards.map((card) => {
          const Icon = card.icon;
          const count = Object.values(moduleAccess).filter((access) => access[card.role]).length;
          return (
            <SectionCard key={card.role} title={card.role} description={`${count} modul dapat diakses`} action={<div className={`flex h-9 w-9 items-center justify-center rounded-xl bg-gradient-to-br ${card.tone} text-white`}><Icon className="h-4 w-4" /></div>}>
              <p className="text-[10px] leading-4 text-[color:var(--muted)]">{card.description}</p>
              <div className="mt-2 flex items-center gap-1.5">
                <Badge tone={card.role === "ADMIN" ? "info" : card.role === "SUPERVISOR" ? "success" : "violet"}>{count}/{Object.keys(moduleAccess).length} modul</Badge>
                <Badge tone="neutral">server-side</Badge>
              </div>
            </SectionCard>
          );
        })}
      </div>

      <SectionCard className="mt-4" title="Permission Matrix" description="Centang = dapat membuka modul; kunci = ditolak di server" noPadding>
        <div className="scroll-thin overflow-x-auto">
          <table className="w-full min-w-[640px] text-left">
            <thead className="bg-[var(--surface-soft)] text-[9px] font-bold uppercase tracking-[0.12em] text-[color:var(--muted-2)]">
              <tr>
                <th className="px-4 py-2.5">Modul</th>
                {(["ADMIN", "SUPERVISOR", "BILLER"] as const).map((role) => <th key={role} className="px-4 py-2.5 text-center">{role}</th>)}
              </tr>
            </thead>
            <tbody>
              {Object.entries(moduleAccess).map(([module, access]) => (
                <tr key={module} className="border-t border-[color:var(--border-soft)] text-xs text-[color:var(--text-soft)]">
                  <td className="px-4 py-2 font-medium">{module}</td>
                  {(["ADMIN", "SUPERVISOR", "BILLER"] as const).map((role) => (
                    <td key={role} className="px-4 py-2 text-center">
                      {access[role] ? (
                        <span className="inline-flex h-6 w-6 items-center justify-center rounded-lg bg-[var(--success-soft)] text-[color:var(--success-strong)]"><Check className="h-3.5 w-3.5" /></span>
                      ) : role === "ADMIN" ? (
                        <span className="inline-flex h-6 w-6 items-center justify-center rounded-lg bg-[var(--surface-soft)] text-[color:var(--muted-3)]"><Lock className="h-3.5 w-3.5" /></span>
                      ) : (
                        <span className="inline-flex h-6 w-6 items-center justify-center rounded-lg bg-[var(--surface-soft)] text-[color:var(--muted-3)]"><Minus className="h-3.5 w-3.5" /></span>
                      )}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-2">
        <SectionCard title="Enforcement" description="Cara kerja akses">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• `requireSession()` di layout control melindungi semua route.</li>
            <li>• `(admin)` layout memanggil `requireRole([`ADMIN`])` di server.</li>
            <li>• `(supervisor)` layout membatasi Admin + Supervisor.</li>
            <li>• Biller yang membuka URL admin diarahkan ke /forbidden.</li>
          </ul>
        </SectionCard>
        <SectionCard title="Prinsip Least Privilege" description="Batasan prototype">
          <div className="space-y-2">
            <div className="flex items-center gap-2 rounded-lg border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2 text-[10px] text-[color:var(--success-strong)]"><Check className="h-3.5 w-3.5" /> Menu difilter berdasarkan role.</div>
            <div className="flex items-center gap-2 rounded-lg border border-[color:var(--success-border)] bg-[var(--success-soft)] px-3 py-2 text-[10px] text-[color:var(--success-strong)]"><Check className="h-3.5 w-3.5" /> Halaman sensitif memiliki guard server.</div>
            <div className="flex items-center gap-2 rounded-lg border border-[color:var(--warning-border)] bg-[var(--warning-soft)] px-3 py-2 text-[10px] text-[color:var(--warning-strong)]"><Lock className="h-3.5 w-3.5" /> Live mode belum dikonfigurasi.</div>
          </div>
          <Button asChild variant="secondary" size="sm" className="mt-3"><a href="/forbidden">Lihat halaman 403 <Lock className="h-3.5 w-3.5" /></a></Button>
        </SectionCard>
      </div>
    </div>
  );
}
