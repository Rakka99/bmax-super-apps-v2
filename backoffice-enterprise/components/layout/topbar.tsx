"use client";

import * as React from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  Bell,
  CheckCheck,
  ChevronDown,
  CircleAlert,
  LogOut,
  Menu,
  Settings,
  ShieldCheck,
  Wifi,
  WifiOff,
} from "lucide-react";
import { logoutAction } from "@/app/login/actions";
import { navGroups, roleLabel } from "@/lib/nav";
import type { NotificationItem, Session } from "@/lib/types";
import { formatTime, relativeTime } from "@/lib/format";
import { useMode } from "./mode-provider";
import { useToast } from "@/components/ui/toast";
import { ThemeSwitcher } from "@/components/theme-switcher";
import { Badge, statusTone } from "@/components/ui/badge";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { cn } from "@/lib/utils";

const initialNotifications: NotificationItem[] = [
  { id: "n1", title: "Sinkronisasi selesai", detail: "1.284 inquiry diproses • 99,2% sukses", severity: "SUCCESS", time: new Date(Date.now() - 9 * 60000).toISOString(), read: false },
  { id: "n2", title: "CPU VPS tinggi", detail: "86% selama 5 menit terakhir", severity: "WARNING", time: new Date(Date.now() - 24 * 60000).toISOString(), read: false },
  { id: "n3", title: "Retry queue meningkat", detail: "174 job menunggu, 12 dead-letter", severity: "CRITICAL", time: new Date(Date.now() - 43 * 60000).toISOString(), read: false },
  { id: "n4", title: "Backup database selesai", detail: "Snapshot 4,8 GB tersimpan", severity: "SUCCESS", time: new Date(Date.now() - 2 * 3600000).toISOString(), read: true },
  { id: "n5", title: "Mock GPS terdeteksi", detail: "2 perangkat biller perlu verifikasi", severity: "WARNING", time: new Date(Date.now() - 3 * 3600000).toISOString(), read: true },
];

const toneClasses: Record<NotificationItem["severity"], string> = {
  SUCCESS: "bg-[var(--success)]",
  WARNING: "bg-[var(--warning)]",
  CRITICAL: "bg-[var(--danger)]",
  INFO: "bg-[var(--primary)]",
};

function pageTitle(pathname: string) {
  return navGroups.flatMap((group) => group.items).find((item) => item.href === pathname)?.label ?? "Control Center";
}

export function Topbar({
  session,
  onOpenMobile,
}: {
  session: Session;
  onOpenMobile: () => void;
}) {
  const pathname = usePathname();
  const { mode, setMode } = useMode();
  const toast = useToast();
  const [now, setNow] = React.useState<Date | null>(null);
  const [notifications, setNotifications] = React.useState(initialNotifications);
  const unread = notifications.filter((item) => !item.read).length;

  React.useEffect(() => {
    setNow(new Date());
    const timer = window.setInterval(() => setNow(new Date()), 30000);
    return () => window.clearInterval(timer);
  }, []);

  function switchMode(next: "demo" | "live") {
    setMode(next);
    if (next === "live") {
      toast({ title: "Live mode belum dikonfigurasi", description: "Prototype menampilkan status disconnected tanpa data palsu.", tone: "warning" });
    } else {
      toast({ title: "Demo mode aktif", description: "Seluruh data berasal dari generator lokal.", tone: "info" });
    }
  }

  return (
    <header className="sticky top-0 z-30 border-b border-[var(--border)] bg-[var(--topbar)] backdrop-blur-xl">
      <div className="flex min-h-[70px] items-center gap-3 px-4 py-3 sm:px-6">
        <button type="button" onClick={onOpenMobile} className="rounded-xl border border-white/80 bg-white/70 p-2 text-[color:var(--text-soft)] shadow-sm md:hidden">
          <Menu className="h-4 w-4" />
          <span className="sr-only">Buka menu</span>
        </button>

        <div className="min-w-0 flex-1">
          <div className="hidden items-center gap-2 text-[10px] font-semibold uppercase tracking-[0.16em] text-[color:var(--muted-2)] xl:flex">
            <span>Control Center</span>
            <span className="h-1 w-1 rounded-full bg-[var(--border-strong)]" />
            <span>Desember 2026</span>
          </div>
          <h1 className="truncate text-[15px] font-semibold tracking-tight text-[color:var(--text)] sm:text-base">{pageTitle(pathname)}</h1>
        </div>

        <div className="hidden items-center gap-2 rounded-xl border border-white/80 bg-white/60 px-3 py-1.5 text-right shadow-sm xl:flex">
          <div>
            <p className="text-[10px] font-semibold uppercase tracking-[0.12em] text-[color:var(--muted-2)]">Waktu server</p>
            <p className="text-xs font-semibold tabular-nums text-[color:var(--text-soft)]">
              {now ? `${formatTime(now)} WIB` : "—"}
            </p>
          </div>
          <span className="text-[10px] text-[color:var(--muted)]">{now ? new Intl.DateTimeFormat("id-ID", { weekday: "short", day: "2-digit", month: "short" }).format(now) : ""}</span>
        </div>

        <div className="hidden items-center gap-2 rounded-xl border border-white/80 bg-white/60 p-1 shadow-sm xl:flex">
          <button
            type="button"
            onClick={() => switchMode("demo")}
            className={cn("rounded-lg px-2.5 py-1.5 text-[10px] font-bold uppercase tracking-[0.1em] transition", mode === "demo" ? "bg-[var(--navy)] text-[color:var(--primary-soft)] shadow" : "text-[color:var(--muted)] hover:text-[color:var(--primary-strong)]")}
            title="Gunakan data simulasi lokal"
          >
            Demo
          </button>
          <button
            type="button"
            onClick={() => switchMode("live")}
            className={cn("rounded-lg px-2.5 py-1.5 text-[10px] font-bold uppercase tracking-[0.1em] transition", mode === "live" ? "bg-[var(--danger-soft)] text-[color:var(--danger-strong)] shadow" : "text-[color:var(--muted)] hover:text-[color:var(--danger-strong)]")}
            title="Live mode membutuhkan konfigurasi backend"
          >
            Live
          </button>
        </div>

        <div className={cn("hidden items-center gap-1.5 rounded-full border px-2.5 py-1 text-[10px] font-semibold xl:flex", mode === "demo" ? "border-[color:var(--success-border)] bg-[var(--success-soft)] text-[color:var(--success-strong)]" : "border-[color:var(--danger-border)] bg-[var(--danger-soft)] text-[color:var(--danger-strong)]")}>
          {mode === "demo" ? <Wifi className="h-3 w-3" /> : <WifiOff className="h-3 w-3" />}
          {mode === "demo" ? "Demo • Local" : "Live • Disconnected"}
        </div>

        <ThemeSwitcher compact />

        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button type="button" className="relative rounded-xl border border-white/80 bg-white/70 p-2 text-[color:var(--text-soft)] shadow-sm transition hover:bg-white" aria-label="Notifikasi">
              <Bell className="h-4 w-4" />
              {unread > 0 ? (
                <span className="absolute -right-1 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-[var(--danger)] px-1 text-[9px] font-bold text-white shadow">{unread}</span>
              ) : null}
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-[340px] p-0">
            <div className="flex items-center justify-between border-b border-[color:var(--border)] px-3.5 py-3">
              <div>
                <p className="text-xs font-semibold text-[color:var(--text)]">Notification Center</p>
                <p className="text-[10px] text-[color:var(--muted-2)]">{unread} belum dibaca</p>
              </div>
              <button
                type="button"
                onClick={() => setNotifications((items) => items.map((item) => ({ ...item, read: true })))}
                className="inline-flex items-center gap-1 rounded-md px-1.5 py-1 text-[10px] font-semibold text-[color:var(--primary-strong)] hover:bg-[var(--primary-soft)]"
              >
                <CheckCheck className="h-3 w-3" /> Tandai dibaca
              </button>
            </div>
            <div className="max-h-[330px] overflow-y-auto p-1.5">
              {notifications.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setNotifications((items) => items.map((entry) => entry.id === item.id ? { ...entry, read: true } : entry))}
                  className={cn("flex w-full items-start gap-2.5 rounded-lg px-2.5 py-2.5 text-left transition hover:bg-[var(--surface-soft)]", !item.read && "bg-[var(--surface-soft)]")}
                >
                  <span className={cn("mt-1 h-2 w-2 shrink-0 rounded-full", toneClasses[item.severity])} />
                  <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-2">
                      <span className="truncate text-[11px] font-semibold text-[color:var(--text-soft)]">{item.title}</span>
                      {!item.read ? <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--primary)]" /> : null}
                    </span>
                    <span className="mt-0.5 block text-[10px] leading-4 text-[color:var(--muted)]">{item.detail}</span>
                    <span className="mt-1 block text-[9px] font-medium uppercase tracking-wide text-[color:var(--muted-3)]">{relativeTime(item.time)}</span>
                  </span>
                </button>
              ))}
            </div>
            <div className="border-t border-[color:var(--border)] p-1.5">
              <Link href={session.role === "ADMIN" ? "/logs" : "/reports"} className="flex items-center justify-center gap-1.5 rounded-lg px-2 py-2 text-[10px] font-semibold text-[color:var(--primary-strong)] hover:bg-[var(--primary-soft)]">
                <CircleAlert className="h-3 w-3" /> Lihat semua aktivitas & alert
              </Link>
            </div>
          </DropdownMenuContent>
        </DropdownMenu>

        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button type="button" className="flex items-center gap-2 rounded-xl border border-white/80 bg-white/70 p-1 pr-2.5 shadow-sm transition hover:bg-white">
              <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-gradient-to-br from-[var(--navy)] to-[var(--navy-soft)] text-[11px] font-bold text-white">{session.initials}</span>
              <span className="hidden text-left sm:block">
                <span className="block max-w-[130px] truncate text-[11px] font-semibold text-[color:var(--text-soft)]">{session.name}</span>
                <span className="block text-[9px] font-medium uppercase tracking-wide text-[color:var(--muted-2)]">{roleLabel(session.role)}</span>
              </span>
              <ChevronDown className="h-3.5 w-3.5 text-[color:var(--muted-2)]" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-60">
            <DropdownMenuLabel>Akun demo</DropdownMenuLabel>
            <div className="px-3 pb-2">
              <p className="text-[11px] font-semibold text-[color:var(--text-soft)]">{session.name}</p>
              <p className="mt-0.5 truncate text-[10px] text-[color:var(--muted-2)]">{session.email}</p>
              <div className="mt-2 flex items-center gap-1.5">
                <Badge tone={statusTone(session.role)}>{session.role}</Badge>
                <Badge tone="neutral">{session.ulp}</Badge>
              </div>
            </div>
            <DropdownMenuSeparator />
            <DropdownMenuLabel>Mode data</DropdownMenuLabel>
            <div className="flex gap-1 px-2 pb-2">
              <button type="button" onClick={() => switchMode("demo")} className={cn("flex-1 rounded-lg px-2 py-1.5 text-[10px] font-bold uppercase tracking-wide transition", mode === "demo" ? "bg-[var(--navy)] text-white" : "bg-[var(--surface-soft)] text-[color:var(--muted)] hover:text-[color:var(--primary-strong)]")}>Demo</button>
              <button type="button" onClick={() => switchMode("live")} className={cn("flex-1 rounded-lg px-2 py-1.5 text-[10px] font-bold uppercase tracking-wide transition", mode === "live" ? "bg-[var(--danger-soft)] text-[color:var(--danger-strong)]" : "bg-[var(--surface-soft)] text-[color:var(--muted)] hover:text-[color:var(--danger-strong)]")}>Live</button>
            </div>
            <DropdownMenuSeparator />
            <DropdownMenuItem asChild>
              <Link href={session.role === "ADMIN" ? "/settings" : session.role === "SUPERVISOR" ? "/performance" : "/customers"}><Settings className="h-3.5 w-3.5" /> Pengaturan akun</Link>
            </DropdownMenuItem>
            {session.role === "ADMIN" ? (
              <DropdownMenuItem asChild>
                <Link href="/audit"><ShieldCheck className="h-3.5 w-3.5" /> Audit aktivitas</Link>
              </DropdownMenuItem>
            ) : null}
            <DropdownMenuSeparator />
            <form action={logoutAction}>
              <button type="submit" className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-xs font-medium text-[color:var(--danger-strong)] transition hover:bg-[var(--danger-soft)]">
                <LogOut className="h-3.5 w-3.5" /> Keluar dari demo
              </button>
            </form>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}
