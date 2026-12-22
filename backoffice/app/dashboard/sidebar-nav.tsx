"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import type { NavItem } from "@/lib/features";

const ICON_PATHS: Record<string, ReactNode> = {
  "/dashboard": (
    <>
      <rect x="3" y="3" width="7" height="7" rx="1.5" />
      <rect x="14" y="3" width="7" height="7" rx="1.5" />
      <rect x="3" y="14" width="7" height="7" rx="1.5" />
      <rect x="14" y="14" width="7" height="7" rx="1.5" />
    </>
  ),
  "/dashboard/operations": (
    <>
      <path d="M3 12h4l2-6 4 12 2-6h6" />
    </>
  ),
  "/dashboard/customers": (
    <>
      <circle cx="9" cy="8" r="3" />
      <path d="M3.5 19c.5-3 2.6-4.7 5.5-4.7s5 1.7 5.5 4.7" />
      <path d="M16 8.5a2.4 2.4 0 0 1 0 4.8" />
      <path d="M17.8 19c-.2-1.3-.6-2.4-1.3-3.3 2 -.1 3.6 1.2 4 3.3" />
    </>
  ),
  "/dashboard/billings": (
    <>
      <path d="M6 3h12v18l-3-2-3 2-3-2-3 2z" />
      <path d="M9 8h6M9 12h6M9 16h3" />
    </>
  ),
  "/dashboard/monitoring": (
    <>
      <path d="M4 20V10M10 20V4M16 20v-7M22 20H2" />
    </>
  ),
  "/dashboard/print-history": (
    <>
      <path d="M7 8V3h10v5" />
      <rect x="4" y="8" width="16" height="8" rx="2" />
      <path d="M7 16v5h10v-5M17 11h.01" />
    </>
  ),
  "/dashboard/gps": (
    <>
      <path d="M12 21s7-5.2 7-11a7 7 0 1 0-14 0c0 5.8 7 11 7 11z" />
      <circle cx="12" cy="10" r="2.5" />
    </>
  ),
  "/dashboard/billers": (
    <>
      <rect x="3" y="5" width="18" height="14" rx="2.5" />
      <circle cx="8.5" cy="11" r="2" />
      <path d="M5.5 16c.3-1.6 1.4-2.5 3-2.5s2.7.9 3 2.5M14 10h4M14 14h4" />
    </>
  ),
  "/dashboard/reports": (
    <>
      <path d="M6 3h9l4 4v14H6z" />
      <path d="M15 3v5h5M9 17v-4M12 17v-7M15 17v-2" />
    </>
  ),
  "/dashboard/broadcast": (
    <>
      <path d="M4 10v4a1 1 0 0 0 1 1h2l4 3V6L7 9H5a1 1 0 0 0-1 1z" />
      <path d="M15 8.5a5 5 0 0 1 0 7M18 5.5a9 9 0 0 1 0 13" />
    </>
  ),
  "/dashboard/biller-master": (
    <>
      <ellipse cx="12" cy="5" rx="8" ry="3" />
      <path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5" />
      <path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6" />
    </>
  ),
  "/dashboard/integrity": (
    <>
      <path d="M12 3l8 3v6c0 5-3.4 8-8 9-4.6-1-8-4-8-9V6z" />
      <path d="M8.5 12l2.4 2.4 4.6-4.8" />
    </>
  ),
  "/dashboard/audit": (
    <>
      <path d="M8 6h12M8 12h12M8 18h12" />
      <circle cx="4" cy="6" r="1" />
      <circle cx="4" cy="12" r="1" />
      <circle cx="4" cy="18" r="1" />
    </>
  ),
};

function NavIcon({ href }: { href: string }) {
  return (
    <svg
      className="sidebar-nav-icon"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.7"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {ICON_PATHS[href] ?? <circle cx="12" cy="12" r="8" />}
    </svg>
  );
}

function isActive(pathname: string, href: string) {
  const path = href.split("#")[0];
  return path === "/dashboard"
    ? pathname === "/dashboard"
    : pathname.startsWith(path);
}

function SidebarLink({
  item,
  showPlus = false,
  onNavigate,
}: {
  item: NavItem;
  showPlus?: boolean;
  onNavigate?: () => void;
}) {
  const pathname = usePathname();
  const active = isActive(pathname, item.href);

  return (
    <Link
      className={`sidebar-nav-link${active ? " is-active" : ""}`}
      href={item.href}
      aria-current={active ? "page" : undefined}
      aria-label={item.label}
      title={item.label}
      onClick={onNavigate}
    >
      <NavIcon href={item.href} />
      <span>{item.label}</span>
      {active ? (
        <span className="sidebar-nav-active-dot" aria-hidden="true" />
      ) : showPlus && item.href !== "/dashboard" ? (
        <span className="sidebar-nav-plus" aria-hidden="true">
          +
        </span>
      ) : null}
    </Link>
  );
}

export function SidebarNav({
  main,
  other,
  onNavigate,
}: {
  main: NavItem[];
  other: NavItem[];
  onNavigate?: () => void;
}) {
  return (
    <nav className="sidebar-nav" aria-label="Navigasi backoffice">
      {main.length ? (
        <div className="sidebar-nav-section">
          <p className="sidebar-section-label">Main menu</p>
          <div className="sidebar-nav-links">
            {main.map((item) => (
              <SidebarLink
                key={`main-${item.href}`}
                item={item}
                showPlus
                onNavigate={onNavigate}
              />
            ))}
          </div>
        </div>
      ) : null}

      {other.length ? (
        <div className="sidebar-nav-section">
          <p className="sidebar-section-label">Others</p>
          <div className="sidebar-nav-links">
            {other.map((item) => (
              <SidebarLink
                key={`other-${item.href}`}
                item={item}
                onNavigate={onNavigate}
              />
            ))}
          </div>
        </div>
      ) : null}
    </nav>
  );
}
