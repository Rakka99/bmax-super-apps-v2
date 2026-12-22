"use client";

import { usePathname } from "next/navigation";

const ROUTES = [
  { prefix: "/dashboard/monitoring", label: "Monitoring / Pelunasan" },
  { prefix: "/dashboard/customers", label: "Pelanggan" },
  { prefix: "/dashboard/billings", label: "Tagihan" },
  { prefix: "/dashboard/transactions", label: "Transaksi" },
  { prefix: "/dashboard/reports", label: "Laporan" },
  { prefix: "/dashboard/print-history", label: "Riwayat Cetak" },
  { prefix: "/dashboard/gps", label: "Monitoring GPS" },
  { prefix: "/dashboard/billers", label: "Pengguna / Biller" },
  { prefix: "/dashboard/biller-master", label: "Master Data" },
  { prefix: "/dashboard/audit", label: "Audit Aktivitas" },
  { prefix: "/dashboard/integrity", label: "Audit Data" },
  { prefix: "/dashboard/operations", label: "Pusat Operasional" },
];

export function TopbarBreadcrumb() {
  const pathname = usePathname();
  const match = ROUTES.find((route) => pathname.startsWith(route.prefix));
  const label = pathname === "/dashboard" ? "Ringkasan" : match?.label ?? "Backoffice";

  return <p className="topbar-eyebrow">BMAX / {label}</p>;
}
