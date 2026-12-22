# LAPORAN AKHIR — BMAX SUPERAPPS ADMIN OPERATIONS CENTER

**Build:** 2.3.1 (versionCode 7) · **Tanggal:** 26 Oktober 2026
**Perangkat uji:** `ed2ec207` (Android 16) · **Database aplikasi:** `bmax.web.id` (self-hosted di VPS)
**Artefak:** `app-release-2.3.1-admin-ops.apk` — SHA-256 `be5449741bf6a62e5086d05743651aae77e622e88512983ec827cf9ea9fa49f1`
**Status:** APK terpasang dan E2E role Admin dijalankan; **belum** ada tindakan perbaikan produksi yang dieksekusi.

---

## A. Hasil audit

### Repository
- Modul tunggal `:app`, Kotlin + Jetpack Compose (Material 3), Room, Supabase Kotlin (`postgrest-kt`), Gradle 9.6.1, AGP dengan `compileSdk 37`, `minSdk 26`.
- ViewModel/Repository: `AdminPanelViewModel`, `AdminOpsViewModel`, `SupabaseRepository` (RPC + Realtime), `BmaxRepository` (fasad).
- **Catatan penting:** direktori kerja ini **bukan repositori git** (tidak ada `.git` dan tidak ada parent repo). Semua perubahan tersimpan sebagai file kerja; tidak ada commit/branch yang bisa dibuat dari sini. Workflow CI tersedia di `.github/workflows/android-production-gate.yml` tetapi tidak dapat dieksekusi tanpa repo/remote.

### Database yang aktif
- Aplikasi dibangun dengan `SUPABASE_URL_HOST=bmax.web.id` (self-hosted, bukan Supabase Cloud).
- Panel memverifikasi **Supabase Local di VPS**: PostgreSQL **17.6**, ukuran DB **572 MB**, koneksi **29–30/100**, cache hit **100%**, lock **0**.
- Supabase Local: **8/9 layanan sehat** (Auth `HEALTHY`, REST, Realtime, Studio, pooler terpantau).
- `sync_jobs` di server: **23.577** job (berjalan 1 · gagal 876 · selesai 12.863).

### VPS dan container (metrik aktual, snapshot 2026-10-26 13:26:52 UTC)
- CPU **6%** (8 core) · RAM **64%** · disk **17%** · status **SEHAT**.
- Docker: **12/14** container berjalan, **0** dilaporkan bermasalah.
- Redis: running, **2,3 MB / 19 key**; Worker Bmax: **running**.
- Retry queue: pending **1**, DEAD **300**, tertua **17.750 menit**; inquiry terakhir `2026-10-26 13:26:33`.

### Masalah yang ditemukan
1. Panel Sinkronisasi menampilkan `0/0` karena hanya membaca antrean Room perangkat, bukan riwayat job server.
2. Retry queue memiliki 300 entri DEAD dan satu entri tertua berumur ±12 hari → indikasi job yang tidak pernah direkonsiliasi.
3. Audit integritas: **10.943** billing `PAID` tanpa nominal valid, plus 10.943 `PAID` dengan nominal belum tersedia (temuan data, **tidak** diperbaiki otomatis).
4. Tidak ada mekanisme monitoring/runbook berbasis bukti sebelum perubahan ini; diagnosis hanya manual.
5. Password keystore masih dideklarasikan sebagai `buildConfigField` di `app/build.gradle.kts` (nilai tidak ikut ke APK rilis karena di-strip R8, tetapi tetap berisiko bila field dipakai lagi).

---

## B. Peta Admin Panel

| Menu lama | Menu baru |
|---|---|
| Dashboard | **Dashboard** (KPI + kartu infrastruktur yang bisa ditekan) |
| — | **Pusat Operasional** (insiden + rekomendasi + riwayat runbook) |
| — | **Monitoring VPS** |
| — | **Docker & Service** |
| — | **Supabase Local** |
| — | **PostgreSQL** |
| — | **Worker & Redis** |
| — | **Audit Data** (read-only) |
| Log Aktivitas (lama) | **Riwayat Insiden & Tindakan** + audit log server |
| Pelanggan, Monitoring, Monitoring GPS, Pengguna/Biller, Laporan, Transaksi | Dipertahankan (halaman existing) |
| Sinkronisasi | Dipertahankan + **riwayat job server** |
| Master Data, Notifikasi | Dipertahankan |
| Pengaturan | **Konfigurasi Sistem** (ambang alert, retensi, interval) |

Tidak ada menu lama yang dihapus tanpa pengganti; role Biller tidak disentuh.

---

## C. Implementasi

### Backend (Supabase self-hosted)
- `supabase/migrations/phase_71_admin_system_health.sql` — `system_health_snapshots` + `admin_get_system_health(p_limit)`.
- `supabase/migrations/phase_72_admin_operations_center.sql` (624 baris):
  - tabel `admin_monitoring_settings`, `admin_ops_requests` (RLS aktif, akses tulis via service role);
  - `admin_assert_access()` (gerbang role server-side), `admin_get_operational_counts()`,
    `admin_run_integrity_audit()` (10 pemeriksaan read-only),
    `admin_request_runbook()`, `admin_cancel_runbook()`, `admin_list_ops_requests()`,
    `admin_get_monitoring_settings()`, `admin_update_monitoring_settings()`.

### Collector VPS
- `scripts/vps_health_collector.py` — mengumpulkan CPU/RAM/disk/load/uptime/Docker/PostgreSQL/Redis/worker, menulis snapshot, dan mengeksekusi runbook yang diizinkan (bukan shell arbitrer).

### Android
- Baru: `util/admin/AdminOpsModels.kt`, `util/admin/AdminOpsViewModel.kt`,
  `ui/screens/adminpanel/AdminOpsPages.kt`, `ui/screens/adminpanel/AdminOpsDetailPages.kt`,
  `ui/screens/adminpanel/AdminPanelUi.kt`.
- Diubah: `AdminPanelScreen.kt` (navigasi 19 halaman + drawer), `SupabaseRepository.kt`
  (RPC ops + `fetchAdminSyncJobAggregate` head-only `count=exact`),
  `BmaxRepository.kt` (delegasi), `AdminPanelViewModel.kt` (state agregat sinkronisasi).

### Runbook yang tersedia
| ID | Level | Prasyarat |
|---|---|---|
| `refresh_health` | L1 | role Admin |
| `probe_services` | L1 | role Admin |
| `restart_worker` | **L2** | role Admin **dan** `p_confirmed = true` dari dialog konfirmasi |

Penolakan server: `RUNBOOK_NOT_ALLOWED` (di luar whitelist), `CONFIRMATION_REQUIRED` (L2 tanpa konfirmasi),
`RUNBOOK_ALREADY_QUEUED` (permintaan ganda < 5 menit).

---

## D. Hasil monitoring

| Komponen | Terverifikasi di aplikasi | Sumber |
|---|---|---|
| VPS | CPU 6%, RAM 64%, disk 17%, 8 core, status SEHAT | `system_health_snapshots` via collector |
| Docker | 12/14 berjalan, 0 bermasalah | Docker API di VPS |
| Supabase Local | 8/9 layanan sehat, Auth HEALTHY | health endpoint lokal + health container |
| PostgreSQL | 17.6, 572 MB, 29–30/100 koneksi, cache 100%, lock 0 | `pg_stat_*` read-only |
| Worker & Redis | running, gagal 24 j 1, stuck 0, retry pending 1, DEAD 300 | tabel job + Redis INFO |
| Sinkronisasi | 23.577 job · 1 berjalan · 876 gagal · 12.863 selesai | `sync_jobs` (head-only count) |

**Belum dapat diverifikasi dari sini:** metrik network I/O per antarmuka, histori tren jangka panjang
(tabel snapshot baru terisi sejak collector dipasang), dan status backup terakhir (tidak ada penanda
backup yang bisa dibaca dari API monitoring).

---

## E. Hasil diagnosis dan perbaikan

- **Insiden terdeteksi:** `RETRY_OLD` (WARN) — “Retry tertua 17.750 menit”, rekomendasi: tinjau retry
  queue, wajib idempotensi + batas percobaan. Setelah `Muat ulang`, hitungan insiden aktif berubah
  menjadi 0 (kondisi dievaluasi ulang terhadap snapshot terbaru) — **bukan** diklaim sebagai perbaikan.
- **Riwayat runbook:** `refresh_health` L1 berstatus `SUCCESS` (diminta 2026-10-25 13:56:05 oleh
  RAHMAT KARDIAT, mulai/selesai 13:57:07) dengan hasil verifikasi “Metrik terbaru berhasil diambil.”
- **Tindakan produksi pada sesi ini:** tidak ada. `restart_worker` (L2) sengaja tidak dijalankan karena
  memerlukan persetujuan eksplisit dan berpotensi memutus job aktif.
- **Risiko terbuka:** 300 entri retry DEAD dan 10.943 billing `PAID` tanpa nominal memerlukan keputusan
  bisnis/data, bukan perbaikan otomatis dari aplikasi.

---

## F. Hasil pengujian dan keamanan

| Uji | Hasil |
|---|---|
| Unit test | **459 test / 59 suite / 0 gagal / 0 error / 7 dilewati** (termasuk `AdminOpsJsonTest`, `MonitoringErrorSanitizeTest`, `OperationalRoleMapperTest`, `AdminPanelLogicTest`) |
| Build release | `BUILD SUCCESSFUL in 24m 59s` — `:app:testDebugUnitTest :app:assembleRelease`, 80 task |
| Validitas APK | `aapt2 dump badging` OK (versionCode 7 / 2.3.1 / targetSdk 37); `apksigner verify` OK |
| Instalasi | `adb install -r` → **Success**; `versionCode=7`, `lastUpdateTime=2026-10-26 20:22:55` |
| Navigasi | 19 halaman dibuka di perangkat, semua render, **0 crash**, PID stabil |
| Permission (kode + SQL) | Router hanya mengarahkan ADMIN/SUPERVISOR ke panel; RPC memakai `admin_assert_access()`; RLS aktif pada ketiga tabel ops |
| Database read-only | Audit Data hanya menjalankan fungsi pembacaan; tidak ada DML/DDL dari aplikasi |
| Runbook | Whitelist 3 runbook, L2 wajib konfirmasi, anti-duplikat 5 menit — ditegakkan di SQL |
| Secret di APK | `service_role`, `SUPABASE_SERVICE_ROLE_KEY`, `postgres://`, `ssh-rsa`, JWT = **0 temuan** |
| Regresi Role Biller | Struktur role/router Biller tidak diubah; unit test role mapper lulus |
| Gerbang CI | `android-production-gate.yml` kini memverifikasi badging + signature APK, memindai dex, dan mengunggah artifact rilis — **belum dijalankan di GitHub** (workspace tanpa repo) |

**Tidak dapat dijalankan:** uji negatif memanggil RPC sebagai akun **Biller** (tidak ada kredensial
Biller di lingkungan ini) dan eksekusi workflow CI (tidak ada repositori git/remote).

---

## G. Rencana lanjutan

1. **Version control:** inisialisasi/pulihkan repositori git agar CI, commit rilis, dan jejak perubahan
   berjalan seperti dipersyaratkan — saat ini seluruh perubahan hanya ada sebagai file kerja.
2. **Uji otorisasi Biller:** jalankan `admin_request_runbook` dan RPC monitoring dengan token Biller,
   pastikan `permission denied`.
3. **Rekonsiliasi retry DEAD (300)** dan 10.943 `PAID` tanpa nominal — butuh keputusan bisnis dan
   prosedur terkontrol (bukan otomatis).
4. **Backup & retensi:** tambahkan penanda backup terverifikasi ke collector agar status backup bisa
   ditampilkan, dan aktifkan retensi snapshot sesuai `admin_monitoring_settings`.
5. **Keamanan build:** pindahkan kredensial keystore dari `buildConfigField` ke environment/secret CI.
6. **Deployment:** perubahan pada `phase_71`/`phase_72` sudah aktif di database `bmax.web.id`; untuk
   lingkungan lain terapkan migrasi secara berurutan dengan backup sebelum eksekusi.
