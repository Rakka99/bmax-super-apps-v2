"use client";

import * as React from "react";
import { AnimatePresence, motion } from "motion/react";
import { X } from "lucide-react";
import type { NavGroup, Session } from "@/lib/types";
import { Sidebar } from "./sidebar";
import { Topbar } from "./topbar";
import { MobileBottomNav } from "./mobile-bottom-nav";
import { PageTransition } from "./page-transition";
import { LiveGuard } from "./live-guard";
import { useTheme } from "./theme-provider";
import { cn } from "@/lib/utils";

export function AppShell({
  session,
  groups,
  children,
}: {
  session: Session;
  groups: NavGroup[];
  children: React.ReactNode;
}) {
  const [collapsed, setCollapsed] = React.useState(false);
  const [mobileOpen, setMobileOpen] = React.useState(false);
  const [manualSidebar, setManualSidebar] = React.useState(false);
  const { theme } = useTheme();

  React.useEffect(() => {
    if (manualSidebar) return;
    setCollapsed(theme === "v64");
  }, [theme, manualSidebar]);

  function toggleSidebar() {
    setManualSidebar(true);
    setCollapsed((value) => !value);
  }

  React.useEffect(() => {
    if (!mobileOpen) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") setMobileOpen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [mobileOpen]);

  return (
    <div className="min-h-screen">
      <aside className={cn("fixed inset-y-0 left-0 z-40 hidden transition-[width] duration-300 md:block", collapsed ? "w-[84px]" : "w-[276px]")}>
        <Sidebar groups={groups} collapsed={collapsed} onToggle={toggleSidebar} />
      </aside>

      <div className={cn("flex min-h-screen flex-col transition-[margin] duration-300", collapsed ? "md:ml-[84px]" : "md:ml-[276px]")}>
        <Topbar session={session} onOpenMobile={() => setMobileOpen(true)} />
        <main className="flex-1 px-3 py-4 pb-24 sm:px-5 sm:py-5 md:px-7 md:pb-8">
          <PageTransition>
            <LiveGuard>{children}</LiveGuard>
          </PageTransition>
        </main>
      </div>

      <MobileBottomNav role={session.role} onMenu={() => setMobileOpen(true)} />

      <AnimatePresence>
        {mobileOpen ? (
          <div className="fixed inset-0 z-50 md:hidden">
            <motion.button
              type="button"
              aria-label="Tutup menu"
              className="absolute inset-0 bg-[var(--navy-deep)]/55 backdrop-blur-sm"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => setMobileOpen(false)}
            />
            <motion.div
              className="absolute inset-y-0 left-0 w-[290px] max-w-[86vw]"
              initial={{ x: -300 }}
              animate={{ x: 0 }}
              exit={{ x: -300 }}
              transition={{ type: "spring", stiffness: 320, damping: 32 }}
            >
              <Sidebar groups={groups} collapsed={false} mobile onNavigate={() => setMobileOpen(false)} />
              <button
                type="button"
                onClick={() => setMobileOpen(false)}
                className="absolute right-3 top-4 rounded-lg bg-[var(--sidebar-hover)] p-2 text-[var(--sidebar-text-soft)] transition hover:bg-[var(--sidebar-active-bg)]"
                aria-label="Tutup menu"
              >
                <X className="h-4 w-4" />
              </button>
            </motion.div>
          </div>
        ) : null}
      </AnimatePresence>
    </div>
  );
}
