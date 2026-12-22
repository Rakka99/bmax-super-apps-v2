# Peta Fitur ADMIN / SUPERVISOR → Backoffice

Sumber acuan: menu panel Android di
`app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelScreen.kt`
dan katalog `backoffice/lib/features.ts`. Status hanya menyatakan apa yang ada
di repo backoffice; tidak mengklaim paritas Android atau CRUD yang belum diuji.

> **2026-12-07:** Halaman `/dashboard/features` (Peta Fitur),
> `/dashboard/notifications` (Notifikasi), dan `/dashboard/incidents`
> (Riwayat Insiden) dihapus dari backoffice beserta menu dan tautannya.

## Matriks menu

| Fitur aplikasi | ADMIN di app | SUPERVISOR di app | Route backoffice | Status backoffice |
|---|---:|---:|---|---|
| Ringkasan | Ya | Ya | `/dashboard` | Tersedia, baca-saja |
| Pusat Operasional | Ya | Tidak | `/dashboard/operations` | Sebagian, ADMIN-only, baca-saja |
| Pelanggan | Ya | Ya | `/dashboard/customers` | Tersedia, CRUD |
| Tagihan | Ya | Ya | `/dashboard/billings` | Tersedia, CRUD |
| Transaksi | Ya | Ya | `/dashboard/transactions` | Tersedia, baca-saja |
| Monitoring | Ya | Ya | `/dashboard/monitoring` | Sebagian, baca-saja |
| Monitoring GPS | Ya | Ya | `/dashboard/gps` | Sebagian, baca-saja, daftar posisi |
| Pengguna / Biller / Biller & Aktivitas | Ya | Ya | `/dashboard/billers` | ADMIN CRUD; SUPERVISOR baca-saja + tautan Aktivitas |
| Laporan | Ya | Ya | `/dashboard/reports` | Sebagian, rekap 6 periode |
| Master Data | Ya | Tidak | `/dashboard/biller-master` | Sebagian, Biller Master saja, ADMIN-only |
| Monitoring VPS | Ya | Tidak | `/dashboard/operations#vps` | Sebagian dari Pusat Operasional |
| Docker & Service | Ya | Tidak | `/dashboard/operations#docker` | Sebagian dari Pusat Operasional |
| Supabase Local | Ya | Tidak | `/dashboard/operations#supabase` | Sebagian dari Pusat Operasional |
| PostgreSQL | Ya | Tidak | `/dashboard/operations#postgresql` | Sebagian dari Pusat Operasional |
| Worker & Redis | Ya | Tidak | `/dashboard/operations#worker` | Sebagian dari Pusat Operasional |
| Audit Data | Ya | Tidak | `/dashboard/integrity` | Tersedia, baca-saja, ADMIN global |
| Sinkronisasi | Ya | Tidak | `/dashboard/operations#worker` | Sebagian: ringkasan angka, bukan antrean/trigger |
| Konfigurasi Sistem | Ya | Tidak | — | Belum dipindahkan |
| Audit Aktivitas | Ya | Ya | `/dashboard/audit` | Tersedia, baca-saja |

## Navigasi per role

- ADMIN: Ringkasan; Pusat Operasional; Pelanggan, Tagihan, Transaksi,
  Monitoring, GPS; Pengguna/Biller, Laporan, Master Data (Biller Master);
  Audit Data, Audit Aktivitas.
- SUPERVISOR: Ringkasan; Pelanggan, Tagihan, Transaksi, Monitoring, GPS;
  Biller & Aktivitas, Laporan, Audit Aktivitas.
- Modul ADMIN-only tidak dirender di sidebar supervisor dan tidak diberi tautan
  pada Peta Fitur.

## Guard dan sumber data

- `requireStaff` memeriksa sesi, profil aktif, dan role staff.
- `requireAdmin` menolak akses langsung non-ADMIN ke halaman/aksi ADMIN-only.
  Halaman yang memakainya: Pusat Operasional, Audit Data, Riwayat Insiden,
  Biller Master (list/new/edit), edit profil biller, dan seluruh aksi Biller
  Master.
- RLS tetap menjadi kontrol data. RPC juga memeriksa role/scope:
  `backoffice_billing_totals`, `admin_tagihan_per_wilayah`,
  `admin_live_biller_locations`, `admin_list_audit_logs`,
  `admin_get_system_health`, `admin_run_integrity_audit`, dan
  `admin_list_ops_requests`; halaman operasional tidak memanggil
  `admin_get_operational_counts` yang terlalu berat.
- `admin_run_integrity_audit` hanya menerima ADMIN global (ADMIN ULP ditolak
  dengan status kosong yang jelas di halaman). `admin_list_ops_requests`
  menerima ADMIN dan mengembalikan riwayat read-only; tidak ada pemanggilan
  `admin_request_runbook`/`admin_cancel_runbook` dari backoffice.
- `biller_master` memakai RLS server phase 90: ADMIN penuh, BILLER hanya baris
  sendiri, SUPERVISOR tidak mendapat baris dan tidak dapat INSERT/UPDATE/DELETE.
  RPC `get_operational_biller_rankings` phase 91 juga tidak lagi membaca nama
  master untuk SUPERVISOR. Bukti query API-level ada di
  `BILLER_MASTER_RLS_VERIFICATION.md`.
- `admin_get_system_health` khusus ADMIN; `admin_live_biller_locations` dan
  `admin_list_audit_logs` terbuka untuk ADMIN/SUPERVISOR dengan scope server.
- `admin_tagihan_per_wilayah` menolak supervisor tanpa ULP pada versi phase 83;
  halaman juga menampilkan empty state sebelum memanggil RPC.

## Gap yang disengaja

- Belum ada halaman/aksi Konfigurasi Sistem.
- Audit Data dan Riwayat Insiden sudah tersedia read-only; aksi perbaikan,
  pemicu runbook, dan pembatalan runbook tetap tidak ada di backoffice.
- Belum ada pemicu sinkronisasi, antrean detail, atau runbook dari backoffice.
- Belum ada ranking biller, feed real-time, tab status sinkronisasi, peta GPS
  interaktif, polling posisi, atau ekspor CSV.
- Belum ada pengelolaan akun/reset password dari backoffice.
- Notifikasi belum memiliki aksi tandai dibaca.
- Pusat Operasional hanya membaca snapshot; tidak ada restart, shell, atau
  perubahan konfigurasi.
- `admin_get_operational_counts` tidak dipakai halaman karena terbukti kena
  statement timeout; Pusat Operasional memakai snapshot worker,
  `backoffice_billing_totals`, dan head count RLS.

## Verifikasi yang dilakukan

- `npm run typecheck` lulus.
- `npm run build` lulus (Next.js 16.4.6); route `/dashboard/integrity` dan
  `/dashboard/incidents` terdaftar, begitu pula seluruh route sebelumnya.
- `/login` merespons 200; seluruh route dashboard baru merespons 307 ke
  `/login?next=...` tanpa sesi.
- Sesi ADMIN ULP (RAHMAT KARDIAT, cakupan Sumedang Kota) dipakai untuk
  membuka `/dashboard/features`, `/dashboard/transactions`,
  `/dashboard/monitoring`, `/dashboard/reports`, `/dashboard/audit`,
  `/dashboard/gps`, `/dashboard/notifications`, `/dashboard/operations`, dan
  `/dashboard/biller-master`. Semua merespons 200 dalam sesi, tanpa alert
  halaman atau error console.
- Halaman `/dashboard/integrity` pada sesi ADMIN ULP menampilkan empty state
  yang menjelaskan bahwa audit hanya untuk ADMIN global; RPC global diuji
  terpisah lewat SQL sebagai ADMIN global: 10 kategori pemeriksaan dan 4
  kategori bermasalah. Halaman `/dashboard/incidents` menampilkan 2 permintaan
  terbaru, tanpa alert, dengan detail JSON read-only.
- Data nyata tampil: 35.484 transaksi/tagihan November 2026, 8 wilayah,
  5 posisi GPS, 25 baris audit pertama, 151 biller master, dan snapshot
  operasional collector 1.1.0. Notifikasi akun ADMIN tersebut kosong (bukan
  error).
- `admin_get_operational_counts` terbukti timeout pada halaman operasional;
  halaman diubah memakai snapshot worker, `backoffice_billing_totals`, dan head
  count RLS sehingga alert hilang.
- Filter `?biller=` pada Transaksi diuji dan menampilkan transaksi milik biller
  yang dipilih; tautan Aktivitas tersedia di daftar biller.
- Sesi SUPERVISOR tidak tersedia pada putaran ini. Navigasi supervisor diuji
  lewat katalog (`navGroupsFor('SUPERVISOR')`): tidak ada tautan Pusat
  Operasional atau Master Data. Penolakan HTTP langsung oleh `requireAdmin`
  belum diuji dengan sesi supervisor nyata.
- RLS `biller_master` diverifikasi memakai role database + klaim JWT yang sama
  dengan PostgREST: SUPERVISOR membaca 0 baris, UPDATE/DELETE 0 baris, dan
  INSERT ditolak RLS; ADMIN tetap membaca 151 baris. RPC ranking juga diuji:
  SUPERVISOR mendapat fallback `53511.sigit`, ADMIN tetap mendapat nama master.
  Detail: lihat `BILLER_MASTER_RLS_VERIFICATION.md`.
