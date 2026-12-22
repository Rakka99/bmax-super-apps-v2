import Link from "next/link";
import { redirect } from "next/navigation";
import {
  Activity,
  ArrowRight,
  BadgeCheck,
  Database,
  Gauge,
  KeyRound,
  MapPin,
  ShieldCheck,
  UserCog,
  Users,
  Zap,
} from "lucide-react";
import { getSession } from "@/lib/session";
import { roleHome } from "@/lib/nav";
import { DEMO_PERSONAS, ROLE_DESCRIPTIONS } from "@/lib/personas";
import type { Role } from "@/lib/types";
import { loginAction } from "./actions";
import { Badge } from "@/components/ui/badge";
import { ThemeSwitcher } from "@/components/theme-switcher";

const roleMeta: Record<Role, { icon: typeof ShieldCheck; label: string; accent: string }> = {
  ADMIN: { icon: ShieldCheck, label: "Admin Global", accent: "from-[var(--primary)] to-[var(--cyan)]" },
  SUPERVISOR: { icon: UserCog, label: "Supervisor", accent: "from-[var(--success)] to-[var(--success-bright)]" },
  BILLER: { icon: MapPin, label: "Billman", accent: "from-[var(--violet)] to-[var(--violet-bright)]" },
};

export default async function LoginPage({ searchParams }: { searchParams: Promise<{ error?: string }> }) {
  const session = await getSession();
  if (session) redirect(roleHome(session.role));
  const { error } = await searchParams;

  return (
    <main className="min-h-screen p-3 sm:p-5 lg:p-7">
      <div className="mx-auto grid min-h-[calc(100vh-1.5rem)] max-w-[1440px] overflow-hidden rounded-[28px] border border-white/70 bg-white/40 shadow-[0_40px_120px_-50px_rgba(4,28,60,0.55)] backdrop-blur-xl sm:min-h-[calc(100vh-2.5rem)] lg:grid-cols-[1.15fr_0.85fr]">
        <section className="hero-gradient relative overflow-hidden px-6 py-8 text-white sm:px-10 sm:py-10 lg:px-12 lg:py-12">
          <div className="pointer-events-none absolute -right-40 -top-40 h-[520px] w-[520px] rounded-full border border-white/10" />
          <div className="pointer-events-none absolute -right-24 -top-24 h-[380px] w-[380px] rounded-full border border-white/10" />
          <div className="pointer-events-none absolute bottom-0 left-1/3 h-72 w-72 rounded-full bg-[var(--cyan)]/20 blur-3xl" />

          <div className="relative flex h-full flex-col">
            <div className="flex items-center gap-3">
              <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-gradient-to-br from-[var(--primary-bright)] to-[var(--primary)] shadow-[0_16px_36px_-14px_rgba(55,182,255,0.9)]">
                <Zap className="h-5 w-5 text-white" fill="currentColor" />
              </div>
              <div>
                <p className="text-sm font-bold tracking-[0.18em]">BMAX</p>
                <p className="text-[10px] font-medium uppercase tracking-[0.22em] text-[color:var(--sidebar-accent)]">SuperApps · PLN Electricity Services</p>
              </div>
            </div>

            <div className="mt-10 max-w-xl lg:mt-16">
              <Badge tone="navy" className="border-white/15 bg-white/10 text-[color:var(--primary-soft)]">ENTERPRISE CONTROL CENTER</Badge>
              <h1 className="mt-4 text-3xl font-semibold leading-[1.08] tracking-[-0.04em] sm:text-4xl lg:text-[46px]">
                Satu pusat kendali untuk operasional <span className="text-[color:var(--sidebar-active-text)]">Bmax SuperApps.</span>
              </h1>
              <p className="mt-4 max-w-lg text-sm leading-6 text-[color:var(--sidebar-text)]">
                Monitoring pelanggan, tagihan, biller, sinkronisasi Pitucode, database, dan infrastruktur dalam satu
                workspace enterprise yang cepat, aman, dan mudah dipahami.
              </p>
            </div>

            <div className="mt-8 grid max-w-xl grid-cols-3 gap-2.5 lg:mt-10">
              {[
                { label: "Pelanggan", value: "145.756" },
                { label: "Tagihan", value: "189.124" },
                { label: "Sync rate", value: "99,2%" },
              ].map((item) => (
                <div key={item.label} className="rounded-xl border border-white/10 bg-white/[0.06] px-3 py-2.5 backdrop-blur">
                  <p className="text-[9px] font-semibold uppercase tracking-[0.14em] text-[color:var(--sidebar-accent)]">{item.label}</p>
                  <p className="mt-1 text-lg font-semibold tabular-nums tracking-tight text-white">{item.value}</p>
                </div>
              ))}
            </div>

            <div className="mt-8 grid max-w-xl gap-2.5 sm:grid-cols-2">
              {[
                { icon: Users, title: "Operasional", text: "Pelanggan, tagihan, biller, GPS" },
                { icon: Database, title: "Data & integrasi", text: "Pitucode, queue, database" },
                { icon: Activity, title: "Infrastruktur", text: "VPS, Docker, worker, Redis" },
                { icon: KeyRound, title: "Tata kelola", text: "RBAC, audit, pengaturan" },
              ].map((item) => {
                const Icon = item.icon;
                return (
                  <div key={item.title} className="flex items-start gap-2.5 rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2.5">
                    <Icon className="mt-0.5 h-4 w-4 shrink-0 text-[color:var(--sidebar-active-text)]" />
                    <div>
                      <p className="text-[11px] font-semibold text-[color:var(--primary-soft)]">{item.title}</p>
                      <p className="mt-0.5 text-[10px] text-[color:var(--sidebar-dim)]">{item.text}</p>
                    </div>
                  </div>
                );
              })}
            </div>

            <div className="mt-auto flex flex-wrap items-center gap-2 pt-8 text-[10px] text-[color:var(--sidebar-dim)]">
              <span className="inline-flex items-center gap-1.5"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success-bright)]" /> Demo environment</span>
              <span className="h-1 w-1 rounded-full bg-white/20" />
              <span>Tidak terhubung database produksi</span>
              <span className="h-1 w-1 rounded-full bg-white/20" />
              <span>v0.1.0</span>
            </div>
          </div>
        </section>

        <section className="flex flex-col justify-center bg-[linear-gradient(160deg,var(--glass-strong-1),var(--glass-strong-2))] px-5 py-8 sm:px-8 lg:px-10">
          <div className="mx-auto w-full max-w-md">
            <div className="flex items-center justify-between">
              <Badge tone="info"><BadgeCheck className="h-3 w-3" /> DEMO LOGIN</Badge>
              <div className="flex items-center gap-2">
                <span className="text-[10px] font-medium text-[color:var(--muted-2)]">Tanpa password</span>
                <ThemeSwitcher compact />
              </div>
            </div>
            <h2 className="mt-4 text-2xl font-semibold tracking-[-0.03em] text-[color:var(--text)]">Masuk ke Control Center</h2>
            <p className="mt-1.5 text-xs leading-relaxed text-[color:var(--muted)]">
              Pilih persona demo. Setiap role memiliki batas akses yang berbeda dan diperiksa di server.
            </p>

            {error ? (
              <div className="mt-4 rounded-xl border border-[color:var(--danger-border)] bg-[var(--danger-soft)] px-3 py-2 text-xs font-medium text-[color:var(--danger-strong)]">
                Role tidak valid. Silakan pilih salah satu persona di bawah.
              </div>
            ) : null}

            <div className="mt-5 space-y-2.5">
              {(Object.keys(DEMO_PERSONAS) as Role[]).map((role) => {
                const persona = DEMO_PERSONAS[role];
                const meta = roleMeta[role];
                const Icon = meta.icon;
                return (
                  <form key={role} action={loginAction}>
                    <input type="hidden" name="role" value={role} />
                    <button
                      type="submit"
                      className="group flex w-full items-center gap-3 rounded-xl border border-[color:var(--border-strong)] bg-[var(--glass-1)] px-3.5 py-3 text-left shadow-sm transition hover:-translate-y-0.5 hover:border-[color:var(--primary-border-strong)] hover:shadow-[0_16px_34px_-22px_var(--shadow-color)]"
                    >
                      <span className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-gradient-to-br ${meta.accent} text-white shadow-sm`}>
                        <Icon className="h-4.5 w-4.5" />
                      </span>
                      <span className="min-w-0 flex-1">
                        <span className="flex items-center gap-2">
                          <span className="text-[13px] font-semibold text-[color:var(--text)]">{meta.label}</span>
                          <span className="text-[9px] font-semibold uppercase tracking-[0.12em] text-[color:var(--muted-3)]">{role}</span>
                        </span>
                        <span className="mt-0.5 block text-[10px] leading-4 text-[color:var(--muted)]">{ROLE_DESCRIPTIONS[role]}</span>
                        <span className="mt-1 block text-[9px] font-medium text-[color:var(--muted-2)]">{persona.email} · {persona.ulp}</span>
                      </span>
                      <ArrowRight className="h-4 w-4 shrink-0 text-[color:var(--muted-3)] transition group-hover:translate-x-0.5 group-hover:text-[color:var(--primary)]" />
                    </button>
                  </form>
                );
              })}
            </div>

            <div className="mt-6 rounded-xl border border-[color:var(--border-strong)] bg-white/60 p-3.5">
              <div className="flex items-center gap-2 text-[10px] font-bold uppercase tracking-[0.12em] text-[color:var(--muted)]">
                <Gauge className="h-3.5 w-3.5 text-[color:var(--primary)]" /> Status lingkungan
              </div>
              <div className="mt-2.5 grid grid-cols-2 gap-2 text-[10px]">
                <div className="flex items-center gap-1.5 text-[color:var(--muted)]"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success-bright)]" /> Demo data lokal</div>
                <div className="flex items-center gap-1.5 text-[color:var(--muted)]"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success-bright)]" /> RBAC server-side</div>
                <div className="flex items-center gap-1.5 text-[color:var(--muted)]"><span className="h-1.5 w-1.5 rounded-full bg-[var(--warning)]" /> Live disconnected</div>
                <div className="flex items-center gap-1.5 text-[color:var(--muted)]"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success-bright)]" /> Audit lokal</div>
              </div>
            </div>

            <p className="mt-5 text-center text-[10px] leading-4 text-[color:var(--muted-3)]">
              Prototype ini tidak mengakses Supabase, VPS, Docker, atau API Pitucode produksi.{" "}
              <Link href="/forbidden" className="font-semibold text-[color:var(--primary-strong)] hover:underline">Pelajari batas akses</Link>
            </p>
          </div>
        </section>
      </div>
    </main>
  );
}
