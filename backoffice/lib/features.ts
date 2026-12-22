import type { StaffRole } from "./roles";

/**
 * Katalog fitur hasil pemetaan panel Android ADMIN/SUPERVISOR ke backoffice.
 *
 * Ini hanya sumber navigasi dan dokumentasi. Otorisasi sebenarnya tetap dilakukan
 * oleh route guard (`requireStaff`/`requireAdmin`) dan RLS/RPC Supabase.
 */
export type FeatureAccess =
  | "penuh"
  | "baca-saja"
  | "sebagian"
  | "tidak-ada"
  | "belum";

export type FeatureStatus = "tersedia" | "sebagian" | "belum";

export type Feature = {
  id: string;
  label: string;
  /** Label menu yang berbeda untuk supervisor (mis. Biller & Aktivitas). */
  navLabel?: Partial<Record<StaffRole, string>>;
  description: string;
  /** Sumber data/aksi yang benar-benar dipakai backoffice. */
  source: string;
  group: "UTAMA" | "DATA" | "ORGANISASI" | "SISTEM" | "AKUN" | "REFERENSI";
  app: Record<StaffRole, boolean>;
  backoffice: Record<StaffRole, FeatureAccess>;
  status: FeatureStatus;
  href?: string;
  /** Grup sidebar; fitur tanpa navGroup tidak ditampilkan di sidebar. */
  navGroup?: Partial<Record<StaffRole, string>>;
};

export const FEATURES: Feature[] = [
  {
    id: "dashboard",
    label: "Ringkasan",
    description:
      "KPI, tren tagihan, kolektibilitas, dan rincian bulanan dalam cakupan ULP.",
    source: "RPC backoffice_billing_totals + RLS customers/profiles",
    group: "UTAMA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard",
    navGroup: { ADMIN: "UTAMA", SUPERVISOR: "HARI INI" },
  },
  {
    id: "operations",
    label: "Pusat Operasional",
    description:
      "Snapshot kesehatan host, Docker, PostgreSQL, worker/Redis, Supabase, alert, dan hitungan operasional. Tidak ada aksi shell/runbook dari backoffice.",
    source:
      "RPC admin_get_system_health + backoffice_billing_totals + head count (read-only)",
    group: "UTAMA",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations",
    navGroup: { ADMIN: "UTAMA" },
  },
  {
    id: "customers",
    label: "Pelanggan",
    description:
      "Daftar dan pencarian pelanggan dalam cakupan; ADMIN dan SUPERVISOR dapat menambah/mengubah data pelanggan.",
    source: "Tabel customers dengan RLS scope profil",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "penuh", SUPERVISOR: "penuh" },
    status: "tersedia",
    href: "/dashboard/customers",
    navGroup: { ADMIN: "DATA", SUPERVISOR: "WILAYAH" },
  },
  {
    id: "billings",
    label: "Tagihan",
    description:
      "Tagihan per periode, pencarian pelanggan, filter status/biller/RBM, dan CRUD operasional.",
    source: "Tabel billings + relasi customers dengan RLS scope profil",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "penuh", SUPERVISOR: "penuh" },
    status: "tersedia",
    href: "/dashboard/billings",
    navGroup: { ADMIN: "DATA", SUPERVISOR: "WILAYAH" },
  },
  {
    id: "transactions",
    label: "Transaksi",
    description:
      "Daftar transaksi/tagihan mentah: RPTAG, admin bank, total invoice, status, kategori, biller, ULP, dan RBM. Read-only.",
    source: "Tabel billings + relasi customers dengan RLS scope profil",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/transactions",
  },
  {
    id: "monitoring",
    label: "Monitoring",
    description:
      "KPI periode dan sebaran tagihan per wilayah. Halaman baca-saja; ranking per biller belum dipindahkan.",
    source: "RPC backoffice_billing_totals + admin_tagihan_per_wilayah",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "sebagian",
    href: "/dashboard/monitoring",
    navGroup: { ADMIN: "DATA", SUPERVISOR: "WILAYAH" },
  },
  {
    id: "print-history",
    label: "Riwayat Cetak",
    description:
      "Log invoice yang berhasil dicetak biller. Status pembayaran mengikuti billing terkini (bukan snapshot saat cetak). Read-only dengan filter waktu, biller, dan pencarian.",
    source:
      "RPC admin_invoice_print_logs (status live dari billings; scope role di server; diisi outbox log_invoice_print)",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/print-history",
    navGroup: { ADMIN: "DATA", SUPERVISOR: "WILAYAH" },
  },
  {
    id: "gps",
    label: "Monitoring GPS",
    description:
      "Peta live posisi terakhir biller, detail provider/baterai/mock/izin latar belakang, jejak hingga 30 hari, alamat OSM, dan cakupan ULP.",
    source:
      "RPC admin_live_biller_locations + admin_biller_location_history (scope role di server)",
    group: "DATA",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/gps",
    navGroup: { ADMIN: "DATA", SUPERVISOR: "WILAYAH" },
  },
  {
    id: "billers",
    label: "Pengguna / Biller",
    navLabel: { SUPERVISOR: "Biller & Aktivitas" },
    description:
      "Akun biller dalam cakupan. ADMIN dapat mengubah profil; SUPERVISOR membaca daftar dan membuka Aktivitas transaksi per biller.",
    source: "Tabel profiles dengan RLS scope ULP",
    group: "ORGANISASI",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "penuh", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/billers",
    navGroup: { ADMIN: "ORGANISASI", SUPERVISOR: "TIM" },
  },
  {
    id: "reports",
    label: "Laporan",
    description:
      "Rekap periode, laporan per wilayah/biller/RBM, tab pencarian multi filter, cetak, dan bagikan WhatsApp.",
    source: "RPC backoffice_billing_totals, admin_tagihan_per_wilayah, admin_tagihan_biller_per_wilayah + customers (read-only)",
    group: "ORGANISASI",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/reports",
    navGroup: { ADMIN: "ORGANISASI", SUPERVISOR: "TIM" },
  },
  {
    id: "broadcast",
    label: "Broadcast",
    description:
      "Kirim pesan resmi hanya ke username prioritas: 24 biller Sumedang Kota dan 43 biller Tanjung Sari. ADMIN ULP Sumedang Kota juga dapat mengirim ke seluruh 67 biller prioritas.",
    source:
      "RPC backoffice_send_broadcast + backoffice_list_broadcasts; target broadcast_priority_billers; penerima disimpan di user_notifications",
    group: "ORGANISASI",
    app: { ADMIN: false, SUPERVISOR: false },
    backoffice: { ADMIN: "penuh", SUPERVISOR: "penuh" },
    status: "tersedia",
    href: "/dashboard/broadcast",
    navGroup: { ADMIN: "ORGANISASI", SUPERVISOR: "TIM" },
  },
  {
    id: "masterdata",
    label: "Master Data",
    description:
      "Baru mencakup Biller Master (nama, username, kode petugas). Ringkasan master data lain dan master pelanggan belum dipindahkan.",
    source: "Tabel biller_master; RLS ADMIN-only (BILLER hanya baris sendiri)",
    group: "ORGANISASI",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "sebagian", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/biller-master",
    navGroup: { ADMIN: "ORGANISASI" },
  },
  {
    id: "vps",
    label: "Monitoring VPS",
    description:
      "Metrik host (CPU, load, RAM, disk, uptime) dari snapshot collector di Pusat Operasional.",
    source: "Snapshot system_health_snapshots via admin_get_system_health",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#vps",
  },
  {
    id: "docker",
    label: "Docker & Service",
    description:
      "Ringkasan container, status running/unhealthy, restart, CPU, dan memori di Pusat Operasional.",
    source: "Snapshot system_health_snapshots via admin_get_system_health",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#docker",
  },
  {
    id: "supabase",
    label: "Supabase Local",
    description:
      "Status dan latensi service Supabase dari snapshot collector di Pusat Operasional.",
    source: "Snapshot system_health_snapshots via admin_get_system_health",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#supabase",
  },
  {
    id: "database",
    label: "PostgreSQL",
    description:
      "Koneksi, ukuran database, cache hit, slow query, dan deadlock dari snapshot collector.",
    source: "Snapshot system_health_snapshots via admin_get_system_health",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#postgresql",
  },
  {
    id: "worker",
    label: "Worker & Redis",
    description:
      "Status worker, job sinkronisasi, retry, scheduler, dan metrik Redis di Pusat Operasional.",
    source: "Snapshot system_health_snapshots via admin_get_system_health",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#worker",
  },
  {
    id: "integrity",
    label: "Audit Data",
    description:
      "Audit integritas read-only: billing yatim, IDPEL duplikat, periode/nominal tidak valid, retry DEAD, dan staging tertunda. Hasil dan sampel ditampilkan tanpa perbaikan otomatis.",
    source: "RPC admin_run_integrity_audit (ADMIN global; read-only)",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "tidak-ada" },
    status: "tersedia",
    href: "/dashboard/integrity",
    navGroup: { ADMIN: "SISTEM" },
  },
  {
    id: "sync",
    label: "Sinkronisasi",
    description:
      "Ringkasan jumlah job dan retry tampil di Pusat Operasional; halaman antrean dan pemicu sinkronisasi belum dipindahkan.",
    source: "Snapshot worker + backoffice_billing_totals",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "sebagian", SUPERVISOR: "tidak-ada" },
    status: "sebagian",
    href: "/dashboard/operations#worker",
  },
  {
    id: "settings",
    label: "Konfigurasi Sistem",
    description:
      "Konfigurasi global dan ambang monitoring tidak ditampilkan karena belum ada alur perubahan yang aman di backoffice.",
    source: "Belum diimplementasikan",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: false },
    backoffice: { ADMIN: "belum", SUPERVISOR: "tidak-ada" },
    status: "belum",
  },
  {
    id: "audit",
    label: "Audit Aktivitas",
    description:
      "Riwayat aksi kritikal dari server, dengan pencarian dan paginasi. Read-only untuk ADMIN dan SUPERVISOR.",
    source: "RPC admin_list_audit_logs (role-check di server)",
    group: "SISTEM",
    app: { ADMIN: true, SUPERVISOR: true },
    backoffice: { ADMIN: "baca-saja", SUPERVISOR: "baca-saja" },
    status: "tersedia",
    href: "/dashboard/audit",
    navGroup: { ADMIN: "SISTEM", SUPERVISOR: "TIM" },
  },
];

const NAV_ORDER: Record<StaffRole, string[]> = {
  ADMIN: ["UTAMA", "DATA", "ORGANISASI", "SISTEM"],
  SUPERVISOR: ["HARI INI", "WILAYAH", "TIM"],
};

export type NavItem = {
  href: string;
  label: string;
};

export type NavGroup = {
  title: string;
  items: NavItem[];
};

export function accessFor(feature: Feature, role: StaffRole) {
  return feature.backoffice[role];
}

export function canOpen(feature: Feature, role: StaffRole) {
  const access = accessFor(feature, role);
  return Boolean(
    feature.href && access !== "tidak-ada" && access !== "belum",
  );
}

export function navGroupsFor(role: StaffRole): NavGroup[] {
  const groups = new Map<string, NavItem[]>();

  for (const feature of FEATURES) {
    const group = feature.navGroup?.[role];
    const access = accessFor(feature, role);

    if (
      !group ||
      !feature.href ||
      access === "tidak-ada" ||
      access === "belum"
    ) {
      continue;
    }

    const items = groups.get(group) ?? [];
    items.push({
      href: feature.href,
      label: feature.navLabel?.[role] ?? feature.label,
    });
    groups.set(group, items);
  }

  return NAV_ORDER[role]
    .map((title) => ({ title, items: groups.get(title) ?? [] }))
    .filter((group) => group.items.length > 0);
}

export function accessLabel(access: FeatureAccess) {
  switch (access) {
    case "penuh":
      return "Penuh";
    case "baca-saja":
      return "Baca-saja";
    case "sebagian":
      return "Sebagian";
    case "tidak-ada":
      return "Tidak ada";
    default:
      return "Belum";
  }
}

export function statusLabel(status: FeatureStatus) {
  switch (status) {
    case "tersedia":
      return "Tersedia";
    case "sebagian":
      return "Sebagian";
    default:
      return "Belum";
  }
}
