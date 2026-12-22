# Changelog — Bmax SuperApps

Format mengikuti Keep a Changelog; versi mengikuti `versionName` di `app/build.gradle.kts`.

## [2.5.6] - 2026-12-02 — versionCode 17

### Diubah
- Copy kartu pelanggan di **Info Pelanggan** memakai **Text Selection** native.
  Tekan lama pada teks (mis. IDPEL), lalu geser handle biru untuk memilih area
  teks yang ingin disalin. Tombol **Detail** di kartu membuka detail pelanggan.
- Baris detail pelanggan juga memakai Text Selection; tap-to-copy per baris
  diganti seleksi teks. Tombol **Salin Semua Info Pelanggan** tetap tersedia.

## [2.5.5] - 2026-12-01 · versionCode 16

### Diperbaiki
- **BL/TH IRISAN 3 bulan** kini tampil lengkap: `OKT26/NOV26/DES26`
  (sebelumnya selalu 2 bulan: `NOV26/DES26`).
- `billings.period_months` (2/3/4) dikirim server → cache Room v12 → label
  struk, preview, detail pelanggan, daftar invoice, dan peta memakai jumlah
  bulan yang benar. Non-IRISAN tetap 1 bulan.
- Backend: migrasi `phase_96_billings_period_months.sql` +
  `phase_97_billings_period_months_trigger.sql` (trigger menurunkan jumlah
  bulan dari audit provider).

## [2.5.4] — 2026-12-01 · versionCode 15

### Diperbaiki
- Label "Prabayar" dihapus dari aplikasi monitoring tagihan PLN **pascabayar**.
  Pelanggan tanpa tagihan periode aktif sekarang berstatus **"Belum Ditagih"**
  (bukan Prabayar, bukan Belum Bayar) di daftar pelanggan, detail pelanggan,
  peta, dan ringkasan jumlah pelanggan.
- Seluruh klasifikasi/probe prabayar dibatalkan: kolom `idpelType` (Room v12),
  tabel `customer_idpel_types`, endpoint prepaid IAK, dan metadata `idpel_type`
  tidak lagi dipakai/ditulis. Integrasi IAK tetap **pascabayar-saja**.

## [2.3.1] — 2026-10-26 · versionCode 7

Rilis: **Admin Operations Center** (Redesain Role Admin, Monitoring VPS/Database, Diagnosis & Runbook).

### Ditambahkan
- Panel Admin 19 halaman: Dashboard, Pusat Operasional, Monitoring VPS, Docker & Service,
  Supabase Local, PostgreSQL, Worker & Redis, Audit Data, Riwayat Insiden, Pelanggan,
  Monitoring, Monitoring GPS, Pengguna/Biller, Laporan, Transaksi, Sinkronisasi,
  Master Data, Notifikasi, Konfigurasi Sistem.
- Telemetri VPS nyata melalui collector (`scripts/vps_health_collector.py`) →
  `system_health_snapshots` → RPC `admin_get_system_health` (CPU, RAM, disk, load, swap,
  uptime, container, PostgreSQL, Redis, worker, retry queue).
- Pusat Operasional: daftar insiden berbasis bukti + rekomendasi, riwayat permintaan runbook
  dengan status verifikasi.
- Runbook terbatas: `refresh_health`, `probe_services` (L1) dan `restart_worker` (L2, wajib
  konfirmasi eksplisit). Eksekusi hanya oleh collector VPS (service role), bukan oleh APK.
- Audit Data read-only (`admin_run_integrity_audit`, 10 pemeriksaan) tanpa perbaikan otomatis.
- Konfigurasi Sistem: ambang alert, retensi snapshot, interval monitoring
  (`admin_get_monitoring_settings` / `admin_update_monitoring_settings`), tercatat di audit log.
- Migrasi `supabase/migrations/phase_71_admin_system_health.sql` dan
  `phase_72_admin_operations_center.sql`.

### Diperbaiki
- Panel Sinkronisasi menampilkan agregat `sync_jobs` dari server (count head-only) sehingga tidak
  lagi "0/0" hanya karena antrean Room perangkat kosong. Nilai tidak terbaca tetap "—", bukan nol.
- Gerbang CI `android-production-gate.yml`: verifikasi APK (badging + `apksigner verify`),
  secret scan isi dex, dan unggah artifact APK rilis.

### Keamanan
- RPC admin memakai `admin_assert_access()` (role server-side) dan RLS aktif pada
  `system_health_snapshots`, `admin_ops_requests`, `admin_monitoring_settings`.
- Nilai rahasia (password DB, service-role key, JWT, connection string) tidak pernah dikirim ke
  aplikasi; halaman Supabase Local menyatakan hal ini secara eksplisit.
- APK rilis diverifikasi tidak memuat `service_role`, `SUPABASE_SERVICE_ROLE_KEY`,
  `postgres://`, maupun `ssh-rsa`.

### Verifikasi rilis
- Unit test: **459 test / 59 suite / 0 gagal / 0 error / 7 dilewati**.
- Build: `BUILD SUCCESSFUL in 24m 59s` (`:app:testDebugUnitTest :app:assembleRelease`).
- APK: `app-release-2.3.1-admin-ops.apk` (5.969.259 byte), targetSdk 37, minSdk 26.
- SHA-256: `be5449741bf6a62e5086d05743651aae77e622e88512983ec827cf9ea9fa49f1`
- Signer: `CN=Smart Biller, O=Bmax` · SHA-256 sertifikat `e02477c4d3dd720f45aef570c2452f78b28609d6dd814197c8360e3d1469a39b`
- E2E perangkat `ed2ec207` (Android 16): 19 halaman, 0 crash — lihat
  `evidence/e2e_admin_ops_v7.md`.
