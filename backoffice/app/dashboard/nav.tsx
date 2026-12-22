"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { NavGroup } from "@/lib/features";

export function NavLinks({
  groups,
  onNavigate,
  ariaLabel = "Navigasi backoffice",
}: {
  groups: NavGroup[];
  onNavigate?: () => void;
  ariaLabel?: string;
}) {
  const pathname = usePathname();

  return (
    <nav aria-label={ariaLabel}>
      {groups.map((group) => (
        <div className="nav-group" key={group.title}>
          <p className="sidebar-label">{group.title}</p>
          <div className="nav-stack">
            {group.items.map((item) => {
              const isActive =
                item.href === "/dashboard"
                  ? pathname === "/dashboard"
                  : pathname.startsWith(item.href.split("#")[0]);

              return (
                <Link
                  key={`${group.title}-${item.href}`}
                  className={`nav-link${isActive ? " is-active" : ""}`}
                  href={item.href}
                  aria-current={isActive ? "page" : undefined}
                  onClick={onNavigate}
                >
                  <span className="nav-dot" aria-hidden="true" />
                  {item.label}
                </Link>
              );
            })}
          </div>
        </div>
      ))}
    </nav>
  );
}
