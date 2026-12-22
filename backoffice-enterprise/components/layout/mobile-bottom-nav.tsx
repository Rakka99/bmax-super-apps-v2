"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Gauge, LayoutGrid, Map, Menu, ReceiptText, Users } from "lucide-react";
import type { Role } from "@/lib/types";
import { roleHome } from "@/lib/nav";
import { cn } from "@/lib/utils";

export function MobileBottomNav({ role, onMenu }: { role: Role; onMenu: () => void }) {
  const pathname = usePathname();
  const items = [
    { href: roleHome(role), label: "Home", icon: Gauge },
    { href: "/customers", label: "Pelanggan", icon: Users },
    { href: "/billings", label: "Tagihan", icon: ReceiptText },
    { href: "/field-mapping", label: "Mapping", icon: Map },
  ];

  return (
    <nav className="fixed inset-x-0 bottom-0 z-40 border-t border-[var(--border)] bg-[var(--topbar)] px-2 pb-[max(0.4rem,env(safe-area-inset-bottom))] pt-1.5 shadow-[0_-12px_30px_-20px_var(--shadow-color)] backdrop-blur-xl md:hidden">
      <div className="mx-auto flex max-w-md items-stretch justify-between">
        {items.map((item) => {
          const active = pathname === item.href;
          const Icon = item.icon;
          return (
            <Link key={item.href} href={item.href} className={cn("flex min-w-0 flex-1 flex-col items-center gap-1 rounded-lg px-1 py-1.5 text-[9px] font-semibold transition", active ? "text-[color:var(--primary-strong)]" : "text-[color:var(--muted-2)]")}>
              <span className={cn("flex h-7 w-9 items-center justify-center rounded-lg transition", active && "bg-[var(--primary-soft)]")}>
                <Icon className="h-4 w-4" strokeWidth={active ? 2.2 : 1.8} />
              </span>
              {item.label}
            </Link>
          );
        })}
        <button type="button" onClick={onMenu} className="flex min-w-0 flex-1 flex-col items-center gap-1 rounded-lg px-1 py-1.5 text-[9px] font-semibold text-[color:var(--muted-2)]">
          <span className="flex h-7 w-9 items-center justify-center rounded-lg">
            <Menu className="h-4 w-4" strokeWidth={1.8} />
          </span>
          Menu
        </button>
      </div>
    </nav>
  );
}
