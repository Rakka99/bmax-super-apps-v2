# ADMIN PANEL BMAX SUPERAPPS — LAPORAN IMPLEMENTASI & VERIFIKASI FINAL

Tanggal: 10 Oktober 2026 · Mesin uji: 4 core / 3,9 GB RAM (Windows, Git Bash, JDK 17, Gradle 9.3.1)
Status singkat: **panel admin V2 sudah ada di repo; putaran ini menutup dua gap nyata (§8 manajemen user + reset password, §15 persistensi audit) dan memverifikasi ulang kompilasi + unit test. Sisa gap dicantumkan apa adanya di §7–§8.**

---

## 1. Yang diverifikasi pada putaran ini (perintah & hasil nyata)

| Perintah | Hasil |
|---|---|
| `./gradlew :app:testDebugUnitTest --tests "*AdminMigrationTest*" --tests "*AdminPanelLogicTest*" --tests "*PasswordResetRequestTest*"` | **BUILD SUCCESSFUL in 16m 25s** — `AdminMigrationTest` 10 test, `AdminPanelLogicTest` 11 test, `PasswordResetRequestTest` 5 test → **26 test, 0 gagal, 0 error** |
| `./gradlew :app:testDebugUnitTest --tests "*AdminUserManagementTest*"` | **BUILD SUCCESSFUL in 13m 46s** — **19 test, 0 gagal, 0 error** (suite baru, lihat §5) |
| `./gradlew :app:testDebugUnitTest --tests com.example.AdminServerTableTest --tests com.example.AdminUserManagementTest --tests com.example.AdminPanelLogicTest --tests com.example.AdminMigrationTest` | **BUILD SUCCESSFUL in 10m 47s** — **57 test, 0 gagal, 0 error** (`AdminServerTableTest` 17 baru, `AdminUserManagementTest` 19, `AdminPanelLogicTest` 11, `AdminMigrationTest` 10) |
| `./gradlew :app:compileDebugKotlin` | **BUILD SUCCESSFUL in 2m 15s** (semua sumber terkini terkompilasi, tidak ada error; hanya warning deprecated ikon yang sudah ada sebelumnya) |
| `./gradlew :app:testDebugUnitTest --tests com.example.AdminMonitoringTabsTest --tests com.example.AdminServerTableTest --tests com.example.AdminUserManagementTest --tests com.example.AdminPanelLogicTest --tests com.example.AdminMigrationTest` | **BUILD SUCCESSFUL in 8m 30s** — **96 test, 0 gagal, 0 error** (`AdminMonitoringTabsTest` 39 baru, `AdminServerTableTest` 17, `AdminUserManagementTest` 19, `AdminPanelLogicTest` 11, `AdminMigrationTest` 10). Jalur eksekusi sama dengan putaran sebelumnya, jadi regression admin panel ikut terverifikasi |

Angka durasi di atas adalah waktu-dinding mesin 4 GB ini dan **bukan** tolok ukur kinerja fitur; konteks biaya build ada di [R8_BUILD_SPEED_REPORT.md](R8_BUILD_SPEED_REPORT.md).

**Yang tidak dapat dijalankan pada putaran ini (bukan lulus):**
- **E2E perangkat** tidak dijalankan. Bukti E2E terakhir berasal dari sesi sebelumnya (sebelum tabel dipindah ke server): [evidence/e2e_admin_panel.md](evidence/e2e_admin_panel.md) (5 Okt 2026, 12/12 menu dirender) dan [evidence/e2e_v2_role_migration.md](evidence/e2e_v2_role_migration.md) (6 Okt 2026, role router + scope).
- **Migrasi `phase_67` belum dijalankan di server** — tidak ada `psql`/kredensial server-side di lingkungan ini (`psql` tidak terpasang; daemon Docker juga mati sehingga Postgres lokal tidak bisa dipakai untuk uji; yang tersedia hanya publishable/anon key yang tidak boleh dipakai untuk DDL). SQL hanya **ditinjau manual**, belum dieksekusi di mana pun. Karena itu **persistensi audit sisi server belum terbukti end-to-end**; halaman Log Aktivitas sengaja jatuh ke mode "sesi ini" dengan catatan jujur.
- **Target performa §20 (P95 dashboard ≤ 3 s, query ≤ 2 s)** belum diukur.

---

## 2. Role-based routing (§1, §2)

| Aspek | Biller | Supervisor | Admin |
|---|---|---|---|
| Dashboard | **Existing — tidak disentuh** | V2 scope wilayah unit | V2 global |
| Entry panel | tidak ada | Profil → "Panel Supervisor" | Profil → "Panel Admin" |
| Gate | **selalu ditolak tanpa flag** | `SUPERVISOR_DASHBOARD_V2` | `ADMIN_DASHBOARD_V2` |
| Fallback | — | `popBackStack()` | `popBackStack()` |

- Route: `BmaxScreen.AdminDashboard = "admin_dashboard"` — [Navigation.kt:47](app/src/main/java/com/example/ui/navigation/Navigation.kt#L47).
- Gate role + kill switch: [MainActivity.kt:518-540](app/src/main/java/com/example/MainActivity.kt#L518-L540) memakai `AdminFeatureFlags.panelAllowedForRole()`; Biller **tidak punya flag** (selalu `false`).
- Titik masuk dari UI: [ProfileScreen.kt:692](app/src/main/java/com/example/ui/screens/profile/ProfileScreen.kt#L692) → `onNavigateToAdminPanel` ([MainActivity.kt:289](app/src/main/java/com/example/MainActivity.kt#L289)).
- Kill switch darurat tanpa deploy: `AdminFeatureFlags.emergencyDisableAll()` — [AdminModels.kt](app/src/main/java/com/example/util/admin/AdminModels.kt).

Navigasi admin memiliki **12 menu sesuai urutan spesifikasi** ([AdminPanelScreen.kt:120-131](app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelScreen.kt#L120-L131)): Dashboard, Pelanggan, Monitoring, Monitoring GPS, Pengguna/Biller, Laporan, Transaksi, Sinkronisasi, Master Data, Notifikasi, Pengaturan, Log Aktivitas.

---

## 3. Pemetaan menu → sumber data nyata (§4)

| # | Menu | Sumber data yang dipakai | Fungsi | Sumber |
|---|---|---|---|---|
| 1 | Dashboard | Room: `customers`, `payments`, `sync_queue`, `field_visits`, `user_notifications`; RPC `get_production_health`; `RealtimeManager.debug` | KPI, grafik, status kategori, performa biller, progres sync, GPS ringkas, aktivitas, health | `AdminPanelViewModel.dashboard/buildDashboard` |
| 2 | Pelanggan | **RPC `admin_list_customers` (paginasi server)** + cache Room hanya untuk memperkaya kolom tagihan yang tidak dikirim RPC | Cari IDPEL/nama/biller di server (jeda 400 ms), filter status, muat halaman berikutnya, **detail pelanggan** | `AdminPanelViewModel.pelangganTable/loadPelanggan`, `PelangganPage` |
| 3 | Monitoring | **Tujuh tab (§6), semuanya sumber server:** (1) Real-time: feed event sesi + **langganan Realtime sempit** `bmax-monitoring-period-<periode>` dengan filter `period` yang dikirim ke server (hidup hanya selama halaman terbuka) dan strip **status koneksi nyata** (SUBSCRIBED, jumlah event diterapkan, umur event terakhir, percobaan ulang, kelas error); (2) Per Biller: RPC `app_get_biller_ranking`; (3) Per Bulan: RPC `get_billing_daily_trend` → agregat bulan; (4) Per Wilayah: ranking server dikelompokkan dengan wilayah dari `admin_list_billers`; (5) Status Tagihan: KPI periode server + peringatan konsistensi; (6) Aktivitas Biller: RPC `admin_list_billings` (filter dikirim ke server); (7) Status Sinkronisasi: antrean Room + `pending_sync` server | 7 tab, drill-down Per Biller → Aktivitas Biller; penyegaran otomatis **hanya** pada tab yang memakai data `billings` (kebijakan murni `AdminMonitoringTabs.shouldRefreshOnBillingEvent`) | `AdminMonitoringTabs.kt`, `MonitoringPage`, `monitoringTrend`/`monitoringKpi`/`aktivitasTable`/`syncMonitor`/`monitoringWatch` |
| 4 | Monitoring GPS | Room `field_visits` (koordinat kunjungan lapangan nyata) + Google Maps | Peta, status LIVE/RECENT/STALE/OFFLINE/NO LOCATION, catatan §44 | `GpsPage`, `AdminGpsUser` |
| 5 | Pengguna / Biller | RPC `admin_list_billers` (500); aksi: Edge Function `admin-password-reset`, RPC `admin_set_profile_active`, RPC `admin_log_audit` (**baru**) | Daftar akun, **reset password**, **aktif/nonaktif**, audit | `PenggunaPage`, `AdminPanelViewModel.resetUserPassword/setUserActive` |
| 6 | Laporan | Room `customers`/`payments` + `billerStats` → `AdminCsv` → share sheet | 4 laporan, export CSV | `LaporanPage` |
| 7 | Transaksi | **RPC `admin_list_billings` (paginasi server)**: RPTAG=`amount`, Admin PLN=`admin_bank`, Total=`total_amount` apa adanya | Cari (IDPEL/nama/status) + filter periode di server, muat halaman berikutnya, ringkasan cakupan baris termuat | `TransaksiPage`/`TransaksiList` |
| 8 | Sinkronisasi | Room `sync_queue` + `SyncWorker` existing + `dashboard.syncPending` (server) | Ring progres, antrean, detail error, pemicu sync existing | `SinkronisasiPage` |
| 9 | Master Data | `dashboard.billerStats`, `activePeriodLabel`, total pelanggan | Ringkasan **baca-saja** | `MasterDataPage` |
| 10 | Notifikasi | Room `user_notifications` | Daftar + penanda belum dibaca | `NotifikasiPage` |
| 11 | Pengaturan | `AdminPermissions.gpsPermissions`, konfigurasi efektif (statis) | Tampilan konfigurasi + daftar izin | `PengaturanPage` |
| 12 | Log Aktivitas | Buffer sesi `AdminAuditLog` + RPC `admin_list_audit_logs` (**baru**) | Riwayat aksi kritikal, filter server-side, paginasi 200 | `AuditPage`, `AdminPanelViewModel.refreshAuditLog` |

**Penting — RPC yang dipanggil aplikasi tetapi TIDAK ada definisinya di migrasi repo ini** (diterapkan langsung ke proyek Supabase produksi, jadi tidak reproduksibel dari repo):
`admin_list_billers`, `admin_list_users`, `admin_list_customers`, `admin_list_billings`, `admin_list_system_configuration`, `admin_set_profile_active`, `admin_refresh_master_customers`, `admin_sync_customers`, `admin_sync_billings`, `reset_biller_password`, `preview_billing_reconciliation`, `apply_billing_reconciliation`, `execute_and_verify_billing_reconciliation`, `run_scheduled_billing_reconciliation`, `run_billing_pipeline`, `get_current_user_context`.
Bukti: `grep -rl "<nama>" supabase/` hanya menemukan penyebutan (mis. revoke di [phase_2_revoke_public_rpc_access.sql](supabase/migrations/phase_2_revoke_public_rpc_access.sql)), bukan `create function`. Hanya migrasi [phase_2](supabase/migrations/phase_2_revoke_public_rpc_access.sql) dan [phase_12](supabase/migrations/phase_12_production_audit_governance.sql) yang menyebut `audit_logs`/`reset_biller_password`, dan tabel `public.audit_logs` sendiri **tidak pernah dibuat migrasi mana pun** — inilah gap yang ditutup oleh `phase_67`.

---

## 4. Fungsi manajemen user & reset password Biller (§8)

Alur wajib 8 langkah → implementasi:

| Langkah spesifikasi | Implementasi |
|---|---|
| 1. Admin memilih akun Biller | `PenggunaPage` → tombol **Reset Password** per akun ([AdminPanelScreen.kt:840+](app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelScreen.kt#L840)) |
| 2. Konfirmasi username + identitas | `ResetPasswordDialog`: username, nama lengkap, role ditampilkan sebelum aksi |
| 3. Backend memeriksa auth & permission Admin | Edge Function `admin-password-reset` memverifikasi bearer + `profiles.role='ADMIN' AND active=true`; RPC baru memverifikasi ulang di SQL |
| 4. Backend memanggil mekanisme resmi provider | `supabaseAdmin.auth.admin.updateUserById(target, { password })` dengan **service role hanya di server** ([admin-password-reset/index.ts](supabase/functions/admin-password-reset/index.ts)) |
| 5. Proses aman | Payload JSON dengan `Content-Type: application/json` (perbaikan `PasswordResetRequest`), HTTP POST + bearer sesi Admin |
| 6. Notifikasi berhasil/gagal | `UserActionState` (`message`, `isError`) ditampilkan di kartu; **sukses hanya jika backend sukses**; dialog reset tetap terbuka bila gagal |
| 7. Tercatat di Audit Log | Buffer sesi selalu; sink server `admin_log_audit` (best-effort) |
| 8. Biller dapat pulih / set password baru | Biller login dengan password baru; mapping `biller_id` & role tidak diubah (tidak ada tulis ke tabel billing) |

**Pagar yang ditambahkan di klien sebelum menyentuh backend** ([AdminUserManagement.kt](app/src/main/java/com/example/util/admin/AdminUserManagement.kt)):
- `AdminPasswordPolicy` — minimal 8 (selaras backend), maksimal 72, wajib huruf+angka, konfirmasi sama, tidak sama dengan username, bukan hanya spasi.
- `AdminUserActionPolicy` — hanya SUPER_ADMIN/ADMIN boleh mengelola; **ADMIN tidak boleh menyentuh akun SUPER_ADMIN** (anti-eskalasi §18); **tidak boleh menonaktifkan akun sendiri**.
- Nilai password tidak disimpan di state, tidak di-log, dan tidak masuk audit: audit hanya mencatat identitas objek + hasil (`AdminUserAudit`).

---

## 5. Perubahan berkas pada putaran ini

| Berkas | Perubahan |
|---|---|
| [AdminUserManagement.kt](app/src/main/java/com/example/util/admin/AdminUserManagement.kt) **(baru)** | Kebijakan password, gerbang RBAC, audit aman, pemetaan baris audit server → entri UI |
| [AdminModels.kt](app/src/main/java/com/example/util/admin/AdminModels.kt) | `AdminAuditLog.Entry.detail`; **sink persistensi** `setSink()` yang menerima setiap entri |
| [AdminPanelViewModel.kt](app/src/main/java/com/example/util/admin/AdminPanelViewModel.kt) | `UserActionState`, `resetUserPassword()`, `setUserActive()`, `refreshUsers()`, sink audit, `serverAudit`/`serverAuditNote`/`refreshAuditLog()`, `onCleared()` melepas sink |
| [AdminPanelScreen.kt](app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelScreen.kt) | `PenggunaPage` + dialog konfirmasi aksi + `ResetPasswordDialog`; `AuditPage` menggabungkan riwayat server + sesi dengan dedup |
| [SupabaseRepository.kt](app/src/main/java/com/example/data/repository/SupabaseRepository.kt) | DTO `AdminAuditLogDto`; RPC `admin_log_audit`, `admin_list_audit_logs` |
| [BmaxRepository.kt](app/src/main/java/com/example/data/repository/BmaxRepository.kt) | Wrapper `logAdminAudit()`, `fetchAdminAuditLogs()` |
| [phase_67_admin_audit_log.sql](supabase/migrations/phase_67_admin_audit_log.sql) **(baru)** | Tabel `audit_logs` bila belum ada + indeks; **append-only** (revoke UPDATE/DELETE); RPC `admin_log_audit` + `admin_list_audit_logs` (SECURITY DEFINER, hanya ADMIN/SUPERVISOR aktif); grant minimal; `notify pgrst`; verifikasi read-only |
| [AdminUserManagementTest.kt](app/src/test/java/com/example/AdminUserManagementTest.kt) **(baru)** | **19 test** untuk §8/§15/§18 (semua lulus) |
| [AdminServerTables.kt](app/src/main/java/com/example/util/admin/AdminServerTables.kt) **(baru)** | Pager server murni (ukuran halaman, offset, dedup, akhir data, batas aman memori), model `AdminTransactionRow`, pemetaan `AdminCustomerDto`/`AdminBillingDto`, ringkasan cakupan baris termuat |
| [AdminServerTableTest.kt](app/src/test/java/com/example/AdminServerTableTest.kt) **(baru)** | **17 test** aturan paginasi + pemetaan baris server (semua lulus) |

### Cakupan test baru (19)
Validasi password (7): kuat, pendek, konfirmasi beda, hanya angka/huruf, sama username, kosong/spasi, batas panjang.
RBAC (4): hanya admin/super admin; admin vs SUPER_ADMIN; tidak boleh menonaktifkan diri; izin reset + teks alasan.
Audit (5): sukses, gagal ber-alasan, aktivasi/deaktivasi, label target, **sink menerima entri & dilepas dengan benar**.
Riwayat server (3): pemetaan baris server, fallback aman tanpa nama/waktu, tanda waktu ISO terbaca.

### Putaran Monitoring (§6): tujuh tab + langganan Realtime sempit

| Berkas | Perubahan |
|---|---|
| [AdminMonitoringTabs.kt](app/src/main/java/com/example/util/admin/AdminMonitoringTabs.kt) **(baru)** | Aturan murni (tanpa Android/Compose): definisi tujuh tab + urutannya, agregat tren harian → per bulan (kolom RPTAG yang belum dikirim server ditandai, **bukan** diisi 0 atau dicampur kolom lain), pengelompokan ranking per wilayah (ember eksplisit `TANPA WILAYAH`, tanpa baris hilang), rincian status tagihan (tugas aktif = UNPAID, histori = PAID) + peringatan ketidakkonsistenan angka server, ringkasan antrean sinkronisasi (`pending_sync` server yang tidak terbaca tetap null + catatan, bukan 0), kebijakan **refresh sempit**, laporan **status koneksi nyata**, format uang terpusat `AdminUiFormat` |
| [AdminPanelViewModel.kt](app/src/main/java/com/example/util/admin/AdminPanelViewModel.kt) | State Monitoring per tab: `monitoringPeriod`, `monitoringWatch` (+ `openMonitoringWatch`/`closeMonitoringWatch`), `monitoringTrend` (trend harian server → agregat bulan), `monitoringKpi` (KPI periode server → status tagihan), `aktivitasTable`/`loadAktivitas` (paginasi `admin_list_billings`), `syncMonitor` (antrean Room + `pending_sync`), `billerWilayah`/`wilayahStats`, `refreshMonitoringTab()` (hanya tab yang memakai data `billings`), `refreshMonitoring()` (muat ulang manual) |
| [AdminPanelScreen.kt](app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelScreen.kt) | `MonitoringPage` menjadi **tujuh tab** (`ScrollableTabRow`), `DisposableEffect` membuka/menutup langganan sempit mengikuti halaman, strip status koneksi yang menua sendiri (usia event), kebijakan refresh sempit dengan jeda tenang 800 ms, `TransaksiList` kini menerima state tabel (dipakai menu Transaksi **dan** tab Aktivitas Biller) |
| [SupabaseRepository.kt](app/src/main/java/com/example/data/repository/SupabaseRepository.kt) | `observeMonitoringPeriodBillings(period)`: channel `bmax-monitoring-period-<periode>` dengan **filter `period` di server** (INSERT + UPDATE), timeout SUBSCRIBED 20 dtk, watchdog status kanal, dan pembersihan kanal yang selalu berjalan |
| [BmaxRepository.kt](app/src/main/java/com/example/data/repository/BmaxRepository.kt) | Siklus hidup langganan sempit `startMonitoringWatch`/`stopMonitoringWatch` + `monitoringWatch` (state, kanal, filter, jumlah event nyata, waktu event terakhir, percobaan ulang, kelas error — tanpa pesan error yang bisa memuat token), wrapper `getMonitoringPeriodKpi()` (scope role) dan `fetchActiveBillingPeriod()` |
| [AdminPanelUi.kt](app/src/main/java/com/example/ui/screens/adminpanel/AdminPanelUi.kt) | `rupiah`/`compact` mendelegasikan ke `AdminUiFormat` (satu sumber aturan format, dapat diuji tanpa Compose) |
| [AdminMonitoringTabsTest.kt](app/src/test/java/com/example/AdminMonitoringTabsTest.kt) **(baru)** | **39 test** (semua lulus): 7 tab & urutannya; kebijakan refresh sempit; agregat bulan (jumlah, urutan, kolom RPTAG hilang → “—”, rasio koleksi, tanggal tak dikenali tidak dibuang, rentang 1–24 bulan); kelompok wilayah (total utuh, ember eksplisit, pencocokan huruf besar/kecil, peta kosong); status tagihan (aktif vs histori, PAID tidak pernah jadi tugas aktif, 4 peringatan konsistensi, pemetaan KPI tidak mengubah nilai); antrean sync (per status, server tidak terbaca ≠ 0); status koneksi (tersambung hanya bila SUBSCRIBED + jaringan ada, offline/RECONNECTING/IDLE/GAGAL, sepi > 5 mnt tetap tersambung, belum ada event ≠ “0 dtk”, label usia per satuan) |

---

## 6. Keamanan & pembatasan akses (§18)

- Otorisasi berlapis: klien (UX) → Edge Function (bearer + `profiles.role/active`) → RPC SQL `SECURITY DEFINER` (role dicek ulang). **Menyembunyikan tombol bukan pengaman** — RPC `admin_log_audit`/`admin_list_audit_logs` melempar `FORBIDDEN_NOT_ADMIN` untuk role lain.
- Tidak ada kredensial server di aplikasi Android (service role hanya di lingkungan Edge Function).
- `audit_logs` dibuat **append-only** lewat cabut `UPDATE`/`DELETE` untuk `anon`/`authenticated`; penulisan hanya via RPC server.
- Audit tidak menyimpan password/token: yang dicatat hanya action, module, identitas objek, dan hasil.
- Tidak ada perubahan RLS tabel operasional maupun formula tagihan pada migrasi ini (tidak ada `ALTER TABLE` pada tabel billing).

---

## 7. Uji terhadap kriteria lulus (§20) — apa adanya

| # | Kriteria | Status |
|---|---|---|
| 1 | Admin masuk navigasi Admin | **Lulus secara kode + E2E sebelumnya** (`e2e_v2_role_migration.md`); belum diuji ulang di perangkat pada putaran ini |
| 2 | Regression Biller 100% | **Tidak dijalankan pada putaran ini.** Nol berkas Biller diubah; gate Biller `false` tetap diverifikasi unit test (`AdminMigrationTest`) |
| 3 | 12 menu: route, permission, data source, fungsi | **Lulus sebagian** — 12 menu ada & dirender; 5 menu masih baca-saja/terbatas (lihat §8) |
| 4 | KPI cocok 100% dengan query acuan | **Belum diverifikasi ulang**; konsistensi diukur 6 Okt terhadap snapshot nyata (6000 = 163+0+55+5782) di `e2e_v2_role_migration.md` |
| 5 | RPTAG/Admin PLN/Denda/Invoice konsisten | **Lulus unit test**: `AdminMigrationTest` (RPTAG tanpa admin PLN; invoice = RPTAG+Admin PLN+Denda) |
| 6 | PAID tidak otomatis jadi UNPAID | **Lulus unit test** (aturan kategori: PAID masuk LUNAS, tidak tampil di Korektif/Irisan/Preventif; PAID-tanpa-nominal ditandai anomali) |
| 7 | Reset password via backend resmi + kegagalan ditangani | **Lulus di sisi kode & test**; keberhasilan backend belum diuji ulang end-to-end pada putaran ini |
| 8 | Tidak ada akses di luar permission | **Lulus sebagian** — guard klien+SQL diuji unit test; tidak ada pentest/API probing pada putaran ini |
| 9 | 100% aksi kritikal menghasilkan audit | **Lulus sebagian** — buffer sesi dijamin; persistensi server aktif setelah `phase_67` diterapkan (belum dijalankan) |
| 10 | Realtime tercermin di Dashboard | **Belum diuji ulang** (E2E 5–6 Okt: `CONNECTED`, event mengalir) |
| 11 | Pagination/pencarian tidak menghilangkan data | **Lulus sebagian** — tabel Pelanggan/Transaksi/per-Biller kini membaca server (offset berurutan, dedup antar-halaman, akhir data terdeteksi, tidak ada batas tampilan tetap). KPI dashboard & ekspor CSV laporan masih memakai cache lokal — lihat §8 |
| 12 | Rollback tanpa merusak data | **Lulus secara rancangan** — kill switch + migrasi aditif, lihat §9 |

---

## 8. Masalah yang belum terselesaikan (gap nyata, tidak diklaim lulus)

1. ~~Paginasi sisi server belum dipakai untuk tabel panel.~~ **Sudah dikerjakan:** Pelanggan ← `admin_list_customers`, Transaksi (dan tab Transaksi di Monitoring) ← `admin_list_billings`, per-Biller ← `app_get_biller_ranking` (drill-down "biller ini" di Monitoring kini membuka tab **Aktivitas Biller**); batas `take(150)`/`take(120)` dihapus. **Sisa yang masih lokal: (a) agregat KPI dashboard** tetap dari cache Room (belum dipindah ke RPC agregat), **(b) ekspor CSV halaman Laporan** masih dari `customerRows` (cache) sehingga ekspor bisa tidak selengkap tabel server, **(c) `admin_list_customers` tidak mengirim kolom tagihan** — kolom itu diisi dari cache lokal dan ditandai `cacheEnriched` (baris tanpa cache menampilkan "—"), **(d) pemuatan halaman berikutnya memakai tombol, belum infinite-scroll**, dan **(e) batas aman 2.000 baris di memori** (bukan batas data server).
2. ~~**Monitoring baru 3 tab dari 7** yang diminta (§6).~~ **Sudah dikerjakan:** tujuh tab kini lengkap dan seluruhnya membaca server (lihat §3 baris 3); tab "Transaksi" di Monitoring digantikan **Aktivitas Biller** (filter biller/periode dikirim ke `admin_list_billings`), dan daftar tagihan penuh tetap di menu Transaksi (§10). **Sisa yang jujur pada rilis ini:** (a) **langganan sempit belum diuji terhadap server produksi/perangkat** — yang terverifikasi hanya aturannya (uji unit), bukan arus event Realtime; (b) filter `period` pada channel mengandalkan kolom `period` ikut terkirim dalam payload replika `billings`; bila tidak, panel menampilkan status "TERSAMBUNG" + "belum ada event" dan tidak pernah mengaku ada event yang masuk (bukan angka karangan); (c) **tab Aktivitas Biller menampilkan urutan server apa adanya** — `admin_list_billings` tidak mengirim kolom waktu, jadi tabel tidak diklaim "terbaru"; (d) Per Bulan membutuhkan kolom RPTAG dari `phase_60` (bila belum diterapkan, nominal bulan tampil "—" dengan penanda, bukan diambil dari `total_amount`); (e) Per Wilayah membutuhkan `region_id`/`ulp_id` terisi di `admin_list_billers` — biller tanpa wilayah tampil pada ember `TANPA WILAYAH` (tidak dibuang, tidak ditebak); (f) penyegaran sempit memakai jeda tenang 800 ms, sehingga dua perubahan yang berjauhan > 800 ms menghasilkan dua permintaan RPC (batas sengaja, bukan penghapusan permintaan).
3. **Transaksi (§10)** belum memiliki pencarian, filter tanggal, dan dialog detail transaksi.
4. **Notifikasi (§13)** belum punya "tandai dibaca"; hanya menampilkan penanda belum dibaca.
5. **Master Data (§12) & Pengaturan (§14)** masih baca-saja; editor menunggu endpoint konfigurasi server.
6. **Laporan (§9)** baru CSV; belum PDF/Excel.
7. **Sinkronisasi (§11)** hanya memicu `SyncWorker` existing; belum ada start/pause/resume/retry-selected karena backend-nya belum diekspos.
8. **Reproduksibilitas backend**: ±16 RPC inti admin (daftar §3) tidak ada definisinya di repo — hanya bisa diverifikasi terhadap server produksi.
9. **`phase_67` belum diterapkan**, sehingga persistensi audit server belum terbukti; UI menampilkan status "sesi ini" secara eksplisit, bukan nol palsu.
10. **Gejala "gagal membaca" GPS**: bila device tidak menyimpan kunjungan berkoordinat, daftar GPS kosong (empty state jujur) — bukan data buatan.

---

## 9. Prosedur rollback (§20.12)

1. **Tampilan Admin** — `AdminFeatureFlags.emergencyDisableAll()` (atau `ADMIN_DASHBOARD_V2=false`): Admin kembali ke sistem existing; **Biller tidak tersentuh** karena Biller tidak memiliki flag dan gate-nya selalu `false`.
2. **Aksi manajemen user** — nonaktifkan tombol lewat `AdminUserActionPolicy` (satu titik), atau cabut izin `execute` pada RPC terkait di server; tidak ada data billing yang berubah.
3. **Migrasi `phase_67`** — seluruh objeknya aditif: rollback = `drop function public.admin_log_audit(...)`, `drop function public.admin_list_audit_logs(...)`, lalu `grant update, delete on public.audit_logs to authenticated` bila ingin mengembalikan hak lama. Tidak ada tabel operasional yang dibuat/diubah, jadi rollback tidak menyentuh pelanggan, tagihan, pembayaran, atau workflow Biller.

---

## 10. Kesimpulan jujur

- Panel admin V2 **ada dan berjalan sebagai kode**: role router terpisah, 12 menu, integrasi data nyata (Room + RPC + realtime), dan gate Biller yang tidak tersentuh.
- Pada putaran ini dua persyaratan yang sebelumnya **hanya UI/tertunda** kini benar-benar tersambung: **aksi manajemen user + reset password lewat backend resmi** (§8) dan **audit log persistensi server** (§15), masing-masing dengan pengaman dan test.
- Verifikasi otomatis: **96 unit test admin hijau** (`AdminMonitoringTabsTest` 39 + tabel server 17 + manajemen user/audit 19 + `AdminPanelLogicTest` 11 + `AdminMigrationTest` 10), kompilasi bersih. Yang **belum** terbukti: E2E perangkat putaran ini, arus event Realtime sempit terhadap server produksi, penerapan `phase_67` di server, regression Biller menyeluruh, dan target P95 §20.
- Monitoring kini **tujuh tab (§6) dan seluruhnya membaca server**: Real-time (feed sesi + fakta **langganan sempit** `bmax-monitoring-period-<periode>` yang dibuka hanya selama halaman tampil), Per Biller, Per Bulan, Per Wilayah, Status Tagihan, Aktivitas Biller, Status Sinkronisasi. Penyegaran otomatis **hanya** menyentuh tab yang memakai data `billings`, dan status koneksi yang ditampilkan adalah fakta langganan (SUBSCRIBED, jumlah event diterapkan, umur event, percobaan ulang, kelas error) — bukan label "LIVE".
- Tabel panel kini **membaca server** (§17): Pelanggan lewat `admin_list_customers`, Transaksi lewat `admin_list_billings`, per-Biller lewat `app_get_biller_ranking` — tanpa batas tampilan tetap, dengan dedup antar-halaman dan deteksi akhir data yang diuji otomatis.
- Yang masih tersisa sebagai pekerjaan berikutnya: **KPI dashboard & ekspor CSV laporan masih memakai cache lokal** (angka KPI dashboard bisa berbeda dari tabel server), halaman berikutnya dimuat lewat tombol (belum infinite-scroll), dan **pembuktian langganan sempit di perangkat/server produksi** (bukti unit test tidak menggantikan uji arus event nyata).
