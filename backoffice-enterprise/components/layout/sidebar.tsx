"use client";

import * as React from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  Activity,
  BarChart3,
  Boxes,
  Cpu,
  Database,
  FileText,
  Gauge,
  History,
  KeyRound,
  LayoutDashboard,
  ListChecks,
  Map,
  PanelLeftClose,
  PanelLeftOpen,
  ReceiptText,
  RefreshCw,
  RotateCcw,
  ScrollText,
  Search,
  Server,
  Settings,
  ShieldCheck,
  UserCog,
  Users,
  Zap,
} from "lucide-react";
import type { NavGroup } from "@/lib/types";
import { cn } from "@/lib/utils";

const icons = {
  LayoutDashboard,
  Gauge,
  Users,
  ReceiptText,
  UserCog,
  Map,
  FileText,
  BarChart3,
  RefreshCw,
  ListChecks,
  RotateCcw,
  Database,
  ShieldCheck,
  Server,
  Boxes,
  Cpu,
  Zap,
  ScrollText,
  Activity,
  KeyRound,
  Settings,
  History,
} as const;

type IconName = keyof typeof icons;

export function Sidebar({
  groups,
  collapsed,
  onToggle,
  mobile = false,
  onNavigate,
}: {
  groups: NavGroup[];
  collapsed: boolean;
  onToggle?: () => void;
  mobile?: boolean;
  onNavigate?: () => void;
}) {
  const pathname = usePathname();
  const [query, setQuery] = React.useState("");

  const filtered = groups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => item.label.toLowerCase().includes(query.toLowerCase())),
    }))
    .filter((group) => group.items.length > 0);

  return (
    <div className={cn("sidebar-shell relative flex h-full flex-col overflow-hidden text-[var(--sidebar-text)]", collapsed && !mobile ? "w-[84px]" : "w-[276px]")}>
      <div className={cn("relative z-10 flex items-center gap-3 px-4 pb-3 pt-5", collapsed && !mobile && "justify-center px-2")}>
        <div className="relative flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-gradient-to-br from-[var(--primary-bright)] to-[var(--primary)] shadow-[0_10px_26px_-10px_rgba(55,182,255,0.9)]">
          <Zap className="h-5 w-5 text-white" fill="currentColor" />
          <span className="absolute -right-0.5 -top-0.5 h-2.5 w-2.5 rounded-full border-2 border-[color:var(--navy)] bg-[var(--success-bright)]" />
        </div>
        {!collapsed || mobile ? (
          <div className="min-w-0">
            <p className="text-[13px] font-bold leading-4 tracking-[0.14em] text-[var(--sidebar-text-soft)]">BMAX</p>
            <p className="text-[10px] font-medium uppercase tracking-[0.2em] text-[color:var(--sidebar-accent)]">SuperApps</p>
          </div>
        ) : null}
      </div>

      {!collapsed || mobile ? (
        <div className="relative z-10 px-3 pb-2">
          <div className="flex items-center gap-2 rounded-xl border border-[var(--sidebar-active-border)] bg-[var(--sidebar-hover)] px-2.5 py-2">
            <Search className="h-3.5 w-3.5 shrink-0 text-[color:var(--sidebar-dim)]" />
            <input
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Cari menu..."
              className="w-full bg-transparent text-[11px] text-[var(--sidebar-text-soft)] outline-none placeholder:text-[color:var(--sidebar-dim)]"
            />
          </div>
        </div>
      ) : null}

      <nav className="scroll-thin relative z-10 flex-1 overflow-y-auto px-2.5 pb-4 pt-1">
        {filtered.map((group) => (
          <div key={group.title} className="mb-3">
            {!collapsed || mobile ? (
              <p className="mb-1 px-2 text-[9px] font-bold uppercase tracking-[0.2em] text-[color:var(--sidebar-dim)]">{group.title}</p>
            ) : (
              <div className="mx-auto mb-2 h-px w-6 bg-[var(--sidebar-active-border)]" />
            )}
            <div className="space-y-0.5">
              {group.items.map((item) => {
                const Icon = icons[item.icon as IconName] ?? LayoutDashboard;
                const active = pathname === item.href;
                return (
                  <Link
                    key={item.href}
                    href={item.href}
                    onClick={onNavigate}
                    title={collapsed && !mobile ? item.label : undefined}
                    className={cn("nav-link", collapsed && !mobile && "justify-center px-0")}
                    data-active={active}
                  >
                    <Icon className={cn("h-[15px] w-[15px] shrink-0", active ? "text-[color:var(--sidebar-active-text)]" : "text-[color:var(--sidebar-icon)]")} strokeWidth={1.8} />
                    {!collapsed || mobile ? <span className="truncate">{item.label}</span> : null}
                    {!collapsed && item.badge ? <span className="ml-auto rounded-full bg-[var(--warning)] px-1.5 py-0.5 text-[9px] font-bold text-[color:var(--warning-strong)]">{item.badge}</span> : null}
                  </Link>
                );
              })}
            </div>
          </div>
        ))}
      </nav>

      {!collapsed || mobile ? (
        <div className="relative z-10 mx-3 mb-2 rounded-xl border border-[var(--sidebar-active-border)] bg-[var(--sidebar-hover)] p-3">
          <div className="flex items-center gap-2 text-[10px] font-semibold uppercase tracking-[0.16em] text-[color:var(--sidebar-accent)]">
            <span className="status-dot pulse-dot text-[color:var(--success-bright)]" />
            Demo Mode
          </div>
          <p className="mt-1.5 text-[11px] font-medium leading-4 text-[color:var(--sidebar-text-soft)]">Data simulasi lokal</p>
          <p className="mt-0.5 text-[10px] leading-4 text-[color:var(--sidebar-dim)]">Tidak terhubung database produksi.</p>
        </div>
      ) : (
        <div className="relative z-10 mx-auto mb-2 h-2 w-2 rounded-full bg-[var(--success-bright)] shadow-[0_0_10px_rgba(71,230,177,0.8)]" />
      )}

      <div className={cn("relative z-10 flex items-center border-t border-[var(--sidebar-active-border)] px-3 py-2.5", collapsed && !mobile ? "justify-center" : "justify-between")}>
        {!collapsed || mobile ? (
          <span className="text-[9px] font-medium uppercase tracking-[0.16em] text-[color:var(--sidebar-dim)]">v0.1.0 · Enterprise</span>
        ) : null}
        {!mobile && onToggle ? (
          <button
            type="button"
            onClick={onToggle}
            className="rounded-lg p-1.5 text-[color:var(--sidebar-dim)] transition hover:bg-[var(--sidebar-hover)] hover:text-[var(--sidebar-text-soft)]"
            aria-label={collapsed ? "Perluas sidebar" : "Ciutkan sidebar"}
          >
            {collapsed ? <PanelLeftOpen className="h-4 w-4" /> : <PanelLeftClose className="h-4 w-4" />}
          </button>
        ) : null}
      </div>
    </div>
  );
}
