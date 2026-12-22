# LAPORAN — BUILD APK RELEASE, INSTALL ADB, E2E RESET PASSWORD ADMIN PANEL

**Tanggal:** 13 Oktober 2026 · **APK:** `app-release.apk` (release, R8, `versionName 2.2`) · **Device:** `ed2ec207` (Android 16)
**Bukti teknis lengkap:** `evidence/e2e_reset_password_release_2026-10-13.md` · **Screenshot:** `evidence/reset_e2e_*.png`
**Kontekstual (putaran sebelumnya):** `ADMIN_PANEL_FINAL_REPORT.md`, `RESET_PASSWORD_FINAL_REPORT.md`, `RESET_PASSWORD_LOGIN_FIX_REPORT.md`

---

## 1. Ringkasan eksekutif

| Permintaan | Status |
|---|---|
| Build APK **release** | **Selesai** — `BUILD SUCCESSFUL in 23m 3s`, APK 5.845.239 byte, SHA-256 `538dd80cc5e0…ab47`, ditandatangani keystore release |
| Install via **adb** | **Selesai** — `adb install -r` → *Success*; `base.apk` di perangkat **byte-identik** dengan hasil build; `flags=0x0` (tidak debuggable); **data & sesi Admin dipertahankan** |
| **E2E Reset Password** di Admin Panel | **Berhasil diuji dan diverifikasi independen** pada akun Biller nyata (`53511.wildan`); ditambah **satu reset kedua oleh pemilik sistem langsung dari panel** (~16:45) yang kredensialnya juga benar-benar berubah |
| Audit trail server | **BUKAN lulus** — `phase_67` belum diterapkan di produksi; hanya buffer sesi. Wajib diselesaikan sebelum klaim "audit 100%" |
| Regression Biller | **Lulus** — 440 unit test, 0 gagal/0 error + aplikasi Biller di perangkat tidak berubah |
| Keamanan | **0 temuan kritikal** pada APK; reset tanpa otorisasi **0 kasus**; 1 temuan HIGH (App Check debug provider) |

Tidak ada perubahan kode aplikasi pada putaran ini (hanya skrip uji/bukti), sehingga APK release yang diuji identik dengan sumber yang ada.

---

## 2. Temuan audit Reset Password (jalur UI → Edge Function → Supabase Auth → DB)

| # | Titik audit | Temuan | Bukti |
|---|---|---|---|
| 1 | Tombol *Reset Password* per baris | Ada, hanya untuk role yang berwenang (`canManage`); tombol `Nonaktifkan` di sebelahnya | dump UI baris target |
| 2 | Handler tombol | `vm.clearUserAction(); resetTarget = u` → dialog konfirmasi berisi identitas target | `AdminPanelScreen.kt` (PenggunaPage) |
| 3 | Dialog & validasi klien | Menampilkan username/nama/role target; `AdminPasswordPolicy` menolak <8 karakter, tanpa huruf+angka, konfirmasi beda, atau sama dengan username | dump + eksekusi nyata |
| 4 | Request ke backend | Edge Function `admin-password-reset` via `client.functions.invoke` | `SupabaseRepository.resetBillerPassword` |
| 5 | Body request | `PasswordResetRequest(target_user_id, new_password)` di-encode eksplisit `Json` + `contentType(Application.Json)` — memperbaiki kegagalan lama *"Fail to prepare request body"* | `RESET_PASSWORD_FINAL_REPORT.md` §1 |
| 6 | Otorisasi backend | Edge Function memverifikasi bearer + `profiles.role/active`; permintaan tanpa sesi Admin ditolak | uji negatif §7 (401 `AUTH_REQUIRED`, 401 `UNAUTHORIZED_INVALID_JWT_FORMAT`) |
| 7 | Pemetaan username → akun Auth | `profiles.id` adalah Auth user id; EF memanggil `auth.admin.getUserById` dan **membatalkan** bila tidak cocok (`TARGET_MAPPING_INVALID`) | `supabase/functions/admin-password-reset/index.ts` |
| 8 | Validasi target | Target harus ada, harus Biller untuk aksi Biller, `biller_id` harus terisi; **enumerasi nama-mirip tidak dipakai** untuk menebak akun | EF + tap berlingkup kartu (`reset-tap`) |
| 9 | Eksekusi reset | `auth.admin.updateUserById(targetUserId, { password })` dengan **service role** di sisi server (tidak pernah ada di APK) | §7 audit APK = 0 kredensial privileged |
| 10 | Konfirmasi provider | EF memeriksa `updated.user.id === targetUserId`; bila tidak terkonfirmasi → 502 `PROVIDER_NO_CONFIRMATION` (status "belum diketahui", bukan diklaim sukses) | kode EF |
| 11 | Error & timeout | Dipetakan ke kelas kegagalan; timeout tidak disamakan dengan gagal (hasil "belum pasti") dan dilarang langsung diulang | `PasswordResetFailure.kt`, `PasswordResetFailureMapper` |
| 12 | Double-click / race | Tombol dan field dinonaktifkan selama `inProgress`; status "Memproses…" | UI + eksekusi nyata |
| 13 | Audit log | Buffer sesi **tercatat**; persistensi **server tidak tersedia** karena RPC `admin_log_audit` belum ada di produksi | §6 evidence |
| 14 | Sesi & login Biller | Password baru **terbukti berlaku** untuk login; sesi lama tidak dicabut (EF melaporkan `session_revocation=NOT_ATTEMPTED`) | §5 evidence |
| 15 | Perubahan data lain | Tidak ada: role target tetap `BILLER`, status `ACTIVE`, data pelanggan/tagihan tidak tersentuh (reinstall release tanpa kehilangan data) | dump kartu + dashboard |
| 16 | Versi library/API | Klien memakai Supabase SDK 2.7.1 (Ktor); reset memakai **Auth Admin API server-side**, bukan API klien | `app/build.gradle.kts`, kode EF |

**Akar masalah yang pernah ada dan sudah diperbaiki (verifikasi ulang putaran ini):**
1. Body request dikirim tanpa `Content-Type` efektif → *"Fail to prepare request body for sending"* → diperbaiki dengan serialisasi eksplisit + `contentType(Json)`. Pada putaran ini request **berhasil terkirim dan diproses** (bukan lagi gagal di klien).
2. Domain login Biller sempat salah (`@bmax.co.id`) sehingga reset "berhasil" tapi login gagal → diperbaiki ke `@bmax.local`. Pada putaran ini pemetaan itu dipakai verifikasi independen dan **berhasil**.

---

## 3. File yang diubah / ditambah pada putaran ini

| Berkas | Perubahan |
|---|---|
| `app/build/outputs/apk/release/app-release.apk` | Artifact build release (tidak di-commit) |
| `evidence/e2e_reset_password_release_2026-10-13.md` | **Baru** — bukti E2E putaran ini |
| `evidence/reset_e2e_1..5_*.png` | **Baru** — screenshot bukti |
| `scripts/verify_biller_password.mjs` | **Baru** — verifikasi kredensial independen (jalur login yang sama; tidak mencetak password/token) |
| `scripts/diag_audit_endpoint.mjs`, `scripts/diag_audit_authed.mjs` | **Baru** — diagnosa read-only keberadaan RPC/tabel audit (dengan kontrol positif) |
| `.gitignore` | Tambah `.e2e_private/` (kredensial sementara hasil uji — tidak pernah di-commit) |
| `.e2e_private/p1.txt` | Nilai password uji (di luar version control) |

Tidak ada berkas aplikasi (`app/src/**`), skema database, atau konfigurasi produksi yang diubah pada putaran ini.

---

## 4. Endpoint & mekanisme autentikasi yang dipakai

- **Reset password:** `POST {SUPABASE_URL}/functions/v1/admin-password-reset`
  Body: `{ "target_user_id": "<uuid profil>", "new_password": "<rahasia>" }` · Header: bearer **sesi Admin** + `apikey` anon.
  Respons sukses memuat `success, code, request_id, target_user_id, target_label, method, password_changed, audit_logged, session_revocation, warning` — **tanpa** nilai password.
- **Login Biller (verifikasi independen):** `POST {SUPABASE_URL}/auth/v1/token?grant_type=password` dengan `email = <username>@bmax.local`.
- **Daftar pengguna panel:** RPC `admin_list_billers` (SECURITY DEFINER; menolak non-admin: `FORBIDDEN_ADMIN_ONLY`).
- **Kredensial privileged:** hanya di lingkungan Edge Function (`service_role`) — 0 di APK (audit §7 evidence).

---

## 5. Hasil pengujian reset (berhasil & gagal)

| Skenario | Hasil nyata di produksi |
|---|---|
| Admin (RAHMAT KARDIAT) reset password `53511.wildan` dari panel | **SUKSES** — UI: *"Password 53511.wildan berhasil direset…"* |
| Password baru **sebelum** reset | **DITOLAK** `400 invalid_credentials` |
| Password baru **sesudah** reset (di luar aplikasi) | **DITERIMA** `200` + access token ⇒ perubahan benar-benar terjadi di Supabase Auth |
| Reset **tanpa** token | `401 AUTH_REQUIRED` — tidak ada perubahan |
| Reset dengan JWT palsu | `401 UNAUTHORIZED_INVALID_JWT_FORMAT` |
| Reset dengan **anon key** sebagai bearer | `401 AUTH_REQUIRED` |
| Password probe "tidak sah" benar-benar terpasang? | **Tidak** (`400`) ⇒ 0 perubahan tanpa otorisasi |
| Audit trail server untuk reset | **Tidak dapat dikonfirmasi** (RPC baca belum ada di produksi) — lihat §6 evidence |
| Reset **kedua oleh pemilik sistem** dari panel (~16:45) | **Bukti tambahan**: password hasil reset pertama menjadi **tidak berlaku** (`400 invalid_credentials`, 3 percobaan 16:47–16:49) ⇒ reset kedua memang mengganti kredensial. Nilai baru dipegang pemilik sistem; sesuai instruksinya putaran ini **tidak** melakukan reset lagi. |

---

## 6. Hasil regression Biller

- `./gradlew testDebugUnitTest` → **BUILD SUCCESSFUL in 6m 33s**; **57 suite, 440 test, 0 failure, 0 error, 7 skipped** (mencakup logika Biller: inquiry, tagihan, invoice/struk, filter, role).
- Perangkat: setelah install release **data tidak berubah** (16.920 pelanggan, 5.859 sudah bayar/34%, periode 202610) dan tampilan/menu Biller tetap seperti sebelumnya.
- Login Biller dengan password baru **berhasil** pada jalur yang sama dengan `signInWith(Email)` aplikasi.
- **Belum** dijalankan penuh sebagai Biller di perangkat (inquiry → bayar → cetak) karena sesi Admin di perangkat tidak boleh dikorbankan (kredensial Admin tidak tersedia untuk login ulang). Ini dinyatakan sebagai batasan, bukan klaim lulus.

---

## 7. Hasil audit keamanan

| Target | Hasil |
|---|---|
| APK release — kredensial privileged | **0** (`service_role`, private key, keystore: tidak ada di paket) |
| APK release — kunci publik | `SUPABASE_URL`, `SUPABASE_ANON_KEY`, Google API key (memang by-design) |
| APK release — temuan HIGH | `com.google.firebase.appcheck.debug` (provider App Check mode debug) ikut terpaket ⇒ **perlu diperbaiki di build release** |
| Password di database/log/audit | Tidak ada: audit memuat identitas objek + hasil saja |
| Recovery/access token di audit log | Tidak ada |
| Unauthorized password reset | **0 kasus** (§5) |
| Reset ke akun salah | **0 kasus** (target diverifikasi 3 lapis: profil target, `getUserById`, tap berlingkup kartu) |
| Permission escalation lewat API | Tidak ditemukan: RPC admin menolak role Biller (`FORBIDDEN_ADMIN_ONLY`), EF menolak tanpa sesi Admin |

---

## 8. Validasi data dashboard (putaran ini)

Dashboard Admin dan Dashboard Biller dirender ulang setelah install release dan menampilkan angka **dari query yang sama seperti sebelumnya** (16.920 pelanggan • 5.859 sudah bayar • 34% • periode 202610; RPTAG tanpa Admin PLN sesuai aturan). Tidak ada perhitungan/formula tagihan yang diubah pada putaran ini, sehingga pengujian ulang akurasi KPI terhadap query acuan **tidak** dilakukan ulang — statusnya mengikuti `ADMIN_PANEL_FINAL_REPORT.md` (yang juga mencatat deviasi kolom kanonik server untuk scope tertentu secara terbuka).

---

## 9. Migrasi database & rollback

- **Belum diterapkan (butuh operator):** `supabase/migrations/phase_67_admin_audit_log.sql` — membuat/menjamin tabel `public.audit_logs` + indeks, sifat *append-only* (revoke UPDATE/DELETE), dan RPC `admin_log_audit` + `admin_list_audit_logs` (SECURITY DEFINER, hanya ADMIN/SUPERVISOR aktif), lalu `notify pgrst`.
  **Bukti bahwa belum diterapkan:** RPC tidak ada di skema produksi (`404 PGRST202`) sementara kontrol `admin_list_billers` menjawab `400 FORBIDDEN_ADMIN_ONLY`; tabel `audit_logs` sendiri ada (`401 permission denied` untuk anon) tetapi RPC baca/tulisnya tidak.
  **Cara menerapkan:** jalankan berkas SQL itu apa adanya di SQL Editor Supabase produksi (seluruh objeknya aditif; tidak menyentuh tabel operasional).
- **Verifikasi setelah diterapkan:** buka panel → *Log Aktivitas*; catatan "Riwayat audit server belum tersedia" harus hilang dan entri `ADMIN_PASSWORD_RESET_REQUESTED` / `ADMIN_PASSWORD_RESET_COMPLETED` (event dari Edge Function) muncul; ulangi `node scripts/diag_audit_authed.mjs`.
- **Rollback:** `drop function public.admin_log_audit(...)`, `drop function public.admin_list_audit_logs(...)`; opsional `grant update, delete on public.audit_logs to authenticated` untuk mengembalikan hak lama. Tidak ada tabel/kolom operasional yang diubah ⇒ rollback tidak menyentuh pelanggan, tagihan, pembayaran, atau workflow Biller.
- Rollback **fungsi UI**: `AdminFeatureFlags.ADMIN_DASHBOARD_V2=false` mengembalikan role Admin ke alur lama tanpa deploy ulang.

---

## 10. Yang belum selesai & alasan teknisnya

1. **Persistensi + pembacaan audit server** — bergantung pada `phase_67` yang butuh eksekusi DDL di produksi; lingkungan ini hanya memegang kunci publik/anon (tidak boleh untuk DDL) dan tidak punya kredensial server-side.
2. **Nilai kredensial final `53511.wildan`** — hasil reset pertama sudah tidak berlaku karena pemilik sistem melakukan reset sendiri dari panel; nilai terakhir dipegang pemilik sistem dan sengaja **tidak** diubah/diuji lagi oleh putaran ini.
3. **Uji negatif "reset oleh sesi Biller"** — diblokir karena tidak ada token Biller sah setelah kredensial berubah; secara tidak langsung sudah terbukti lewat penolakan RBAC server-side.
4. **Forced password change / pencabutan sesi paksa** — tidak didukung SDK/Supabase saat ini; EF melaporkan statusnya apa adanya (`NOT_ATTEMPTED`) dan dokumen ini tidak mengklaim fitur itu ada.
5. **Temuan HIGH App Check debug provider** — perbaikan memerlukan perubahan konfigurasi build + rebuild 23 menit + install ulang; sengaja **tidak** dicampur ke putaran ini agar artifact yang diuji tetap konsisten dengan sumber.

---

## 11. Langkah operator yang direkomendasikan (urut prioritas)

1. Pastikan Biller `53511.wildan` sudah memakai password final yang Anda pegang (reset kedua Anda pada ~16:45 sudah menggantinya). Bila ingin verifikasi cepat kapan saja: `node scripts/verify_biller_password.mjs 53511.wildan <password>` — skrip ini tidak pernah mencetak password maupun token.
2. Terapkan `phase_67_admin_audit_log.sql` di produksi, lalu ulangi verifikasi Log Aktivitas.
3. Hapus provider App Check mode debug dari build release, rebuild, dan ulangi E2E singkat (reset + verifikasi kredensial) pada APK baru.
