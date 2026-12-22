import type { NavGroup, Role } from "./types";

const all: Role[] = ["ADMIN", "SUPERVISOR", "BILLER"];
const adminSupervisor: Role[] = ["ADMIN", "SUPERVISOR"];
const adminOnly: Role[] = ["ADMIN"];

export const navGroups: NavGroup[] = [
  {
    title: "OVERVIEW",
    items: [
      { href: "/dashboard-admin", label: "Dashboard Admin", icon: "LayoutDashboard", roles: adminOnly },
      { href: "/dashboard-supervisor", label: "Dashboard Supervisor", icon: "Gauge", roles: adminSupervisor },
    ],
  },
  {
    title: "OPERATIONAL",
    items: [
      { href: "/customers", label: "Manajemen Pelanggan", icon: "Users", roles: all },
      { href: "/billings", label: "Manajemen Tagihan", icon: "ReceiptText", roles: all },
      { href: "/billers", label: "Manajemen Billman", icon: "UserCog", roles: adminSupervisor },
      { href: "/field-mapping", label: "Mapping Lapangan", icon: "Map", roles: all },
      { href: "/invoices", label: "Invoice & Pembayaran", icon: "FileText", roles: all },
      { href: "/reports", label: "Laporan Operasional", icon: "BarChart3", roles: adminSupervisor },
    ],
  },
  {
    title: "DATA & INTEGRATION",
    items: [
      { href: "/pitucode-sync", label: "Sinkronisasi Pitucode", icon: "RefreshCw", roles: adminOnly },
      { href: "/sync-queue", label: "Sync Queue", icon: "ListChecks", roles: adminOnly },
      { href: "/retry-queue", label: "Retry Queue", icon: "RotateCcw", roles: adminOnly },
      { href: "/database", label: "Database Management", icon: "Database", roles: adminOnly },
      { href: "/data-integrity", label: "Data Integrity", icon: "ShieldCheck", roles: adminOnly },
    ],
  },
  {
    title: "INFRASTRUCTURE",
    items: [
      { href: "/vps", label: "VPS Monitoring", icon: "Server", roles: adminOnly },
      { href: "/docker", label: "Docker Monitoring", icon: "Container", roles: adminOnly },
      { href: "/workers", label: "Worker Monitoring", icon: "Cpu", roles: adminOnly },
      { href: "/redis", label: "Redis Monitoring", icon: "Zap", roles: adminOnly },
      { href: "/logs", label: "System Logs", icon: "ScrollText", roles: adminOnly },
      { href: "/performance", label: "Performance Analytics", icon: "Activity", roles: adminSupervisor },
    ],
  },
  {
    title: "ADMINISTRATION",
    items: [
      { href: "/users", label: "User Management", icon: "UserRoundCog", roles: adminOnly },
      { href: "/roles", label: "Role & Permission", icon: "KeyRound", roles: adminOnly },
      { href: "/settings", label: "Pengaturan Sistem", icon: "Settings", roles: adminOnly },
      { href: "/audit", label: "Audit Trail", icon: "History", roles: adminOnly },
    ],
  },
];

export function navFor(role: Role): NavGroup[] {
  return navGroups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => item.roles.includes(role)),
    }))
    .filter((group) => group.items.length > 0);
}

export function canAccess(role: Role, pathname: string) {
  const item = navGroups.flatMap((group) => group.items).find((entry) => entry.href === pathname);
  return item ? item.roles.includes(role) : true;
}

export function roleHome(role: Role) {
  if (role === "ADMIN") return "/dashboard-admin";
  if (role === "SUPERVISOR") return "/dashboard-supervisor";
  return "/customers";
}

export function roleLabel(role: Role) {
  if (role === "ADMIN") return "Admin Global";
  if (role === "SUPERVISOR") return "Supervisor";
  return "Billman";
}
