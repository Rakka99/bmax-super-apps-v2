# Laporan: Perbaikan Pencarian Pelanggan GLOBAL (phase_68) — Akar Masalah, Perbaikan, dan Bukti

Tanggal: **2026-10-13** • Ruang lingkup: **Role BILLER** (kotak pencarian multi-filter di menu
Info Pelanggan dan Tagihan). Tidak ada perubahan perilaku Biller selain pencarian yang kini
benar-benar lintas-biller.

---

## 1. Temuan audit

Permintaan awal: "pencarian global (semua biller) belum aktif di server" — dua pemeriksaan E2E
lintas-biller (2026-10-11) GAGAL dan aplikasi menampilkan catatan jujur:

> "Pencarian global belum aktif di server — hasil hanya mencakup pelanggan Anda"

Verifikasi katalog yang dijalankan di Supabase SQL Editor (bukti pengguna) menunjukkan ketiganya
bernilai benar:

```text
rpc_ada   boleh_authenticated   security_definer
true      true                  true
```

Artinya laporan aplikasi bukan soal fungsi tidak ada. Temuan bertahap:

1. **Fungsi ada dan terjangkau PostgREST.** Probe HTTP dengan kunci anon ke
   `POST /rest/v1/rpc/search_global_customers` mengembalikan
   `HTTP 400 {"code":"P0001","message":"Authentication required"}` — permintaan **sampai ke badan
   fungsi** (cek `auth.uid()`), bukan `PGRST202/404`. Nama argumen (`p_query`,`p_limit`,`p_offset`)
   cocok. Jadi kegagalan baru muncul pada **sesi terautentikasi**, dan tidak terlihat dari luar.
2. **Perangkat membuktikan RPC memang dipanggil dan gagal.** Diagnostik di CPH2755: sebelum
   mengetik, label = "Pencarian mencakup semua biller…"; **setelah mengetik** satu karakter,
   label berubah menjadi "Pencarian global belum aktif di server — hasil hanya mencakup pelanggan
   Anda". Pemeriksaan status sesi/JWT (ping 401 pada cold-start, `watchdog refresh sesi ok=true`,
   realtime SUBSCRIBED) menunjukkan penyebabnya **bukan** token: label tetap berubah walau sesi
   baru disegarkan.
3. **Akar masalah ditemukan di SQL.** Badan `phase_68` menyebut tipe/fungsi PostGIS **tanpa nama
   skema**:

   ```sql
   case when c.koordinat is not null then st_y(c.koordinat::geometry) end
   ```

   sementara fungsinya dijalankan dengan `set search_path=public`. Di database produksi objek
   PostGIS berada di skema **`extensions`** (tercatat di `phase_42_fix_operational_customer_search_geometry.sql`;
   `phase_8/39/12` pun memakai `extensions.st_*`). PostgreSQL menyelesaikan nama tipe saat
   pernyataan **disiapkan**, sehingga setiap panggilan gagal dengan:

   ```text
   SQLSTATE 42704   ERROR: type "geometry" does not exist
   ```

   Pembuatan fungsinya tetap melaporkan `Success` karena PostgreSQL baru memvalidasi badan
   plpgsql ketika **dijalankan** — inilah sebab kegagalan tidak terlihat di katalog.

**Dugaan yang sudah dieliminasi** (dengan bukti, bukan asumsi): RPC tidak ada (katalog + probe anon),
GRANT/role salah (katalog: `boleh_authenticated=true`; probe anon mencapai badan fungsi), cache
skema PostgREST basi (probe anon menemukan fungsi), token kedaluwarsa (label tetap berubah setelah
refresh sesi), serta decode respons (unit test `GlobalSearchRpcDecodeTest` + label jujur).

---

## 2. Perbaikan

### 2.1 Server — `phase_69_fix_global_customer_search_geometry.sql` (baru)

Membangun ulang `public.search_global_customers` dengan:

- **skema PostGIS dideteksi dari katalog** (`pg_type` untuk `geometry`, `pg_proc` untuk `st_y`),
  lalu badan fungsi dibangun lewat `format(..., %I.st_y(c.koordinat::%I.geometry))`. Tidak menebak
  `public`/`extensions`; bila PostGIS tidak ada, latitude/longitude diisi `NULL` dan pencarian tetap
  berjalan.
- **kolom tabel staging diperiksa satu per satu** (`information_schema.columns`): kolom yang tidak
  ada diganti `NULL` sehingga satu kolom hilang tidak mematikan seluruh pencarian.
- **self-check**: menjalankan fungsi sekali sebagai sesi biller tiruan (klaim JWT `set_config`) dan
  **berhenti dengan pesan asli** bila masih gagal — tidak ada "Success" palsu.
- Menutup dengan tabel laporan tata letak (`skema_geometry`, `skema_st_y`, `kolom_staging`, `rpc_ada`).

Idempotent, tidak menyentuh data. `revoke ... from anon` + `grant ... to authenticated` dipertahankan.

### 2.2 Validasi lokal (PostgreSQL 18.6, WSL) — dua tata letak skema

| Tata letak PostGIS | Sebelum phase_69 | Sesudah phase_69 |
|---|---|---|
| `extensions` (tata letak produksi) | **GAGAL**: `type "geometry" does not exist` (3 pernyataan) | **BERHASIL**: `baris=4`, `biller_berbeda=2`, `ada_latitude=2` |
| `public` | berhasil | berhasil (tanpa regresi) |

Bukti: [evidence/phase68_69_local_verify.txt](evidence/phase68_69_local_verify.txt)
(fixture: [scripts/local_pg_fixture_phase68.sql](scripts/local_pg_fixture_phase68.sql),
uji: [scripts/local_pg_test_phase68_69.sql](scripts/local_pg_test_phase68_69.sql),
skrip: [scripts/local_verify_phase68_69.sh](scripts/local_verify_phase68_69.sh)).

### 2.3 Alat uji perangkat

[scripts/e2e_device_search_receipt.mjs](scripts/e2e_device_search_receipt.mjs): kartu hasil dibaca
dari **beberapa layar** (menggulir), ditambah pemeriksaan **label cakupan setelah pencarian**, dan
pesan kegagalan yang menyebut `phase_68` + `phase_69`. Pemeriksaan lama hanya melihat layar pertama
(hasil diurutkan menurut nama pelanggan) sehingga bisa gagal walau server sudah benar.

---

## 3. Hasil pengujian perangkat (CPH2755)

APK `app-release.apk` (v2.2, sha256 `159b70ed…`, `assembleRelease` BUILD SUCCESSFUL 39m53s,
`adb install -r` = Success) — **38/38 pemeriksaan PASS**
([evidence/e2e_device_phase68_69_2026-10-13.md](evidence/e2e_device_phase68_69_2026-10-13.md)):

- pencarian lintas-biller: `RAHMAT KARDIAT / DADAN WIJAYA / DEDE NURROHMAN BAHTIAR` (30 kartu);
- tagihan pelanggan biller lain tampil di menu Tagihan (IDPEL `535111367144`, biller `DADAN WIJAYA`);
- pencarian IDPEL / kode RBM / gardu+RBM (AND) / tarif-daya; keadaan kosong untuk kata kunci hampa;
- halaman CETAK INVOICE (`STRUK PEMBAYARAN TAGIHAN LISTRIK`, ringkasan ADMIN BANK & TOTAL BAYAR);
- tanpa crash.

Audit rahasia APK: `AUDIT_CRITICAL=0`; suite unit test hijau sebelum build rilis.

---

## 4. Berkas yang diubah/ditambahkan

| Berkas | Perubahan |
|---|---|
| [supabase/migrations/phase_69_fix_global_customer_search_geometry.sql](supabase/migrations/phase_69_fix_global_customer_search_geometry.sql) | **baru** — perbaikan + self-check |
| [PANDUAN_SQL_PHASE_68.md](PANDUAN_SQL_PHASE_68.md) | Langkah 1b (wajib jalankan phase_69) + penjelasan gejala |
| [scripts/local_pg_fixture_phase68.sql](scripts/local_pg_fixture_phase68.sql) | **baru** — fixture dua biller, PostGIS di skema terpisah |
| [scripts/local_pg_test_phase68_69.sql](scripts/local_pg_test_phase68_69.sql) | **baru** — uji panggilan sebagai sesi biller |
| [scripts/local_verify_phase68_69.sh](scripts/local_verify_phase68_69.sh) | **baru** — validasi dua tata letak skema |
| [scripts/e2e_device_search_receipt.mjs](scripts/e2e_device_search_receipt.mjs) | gulir banyak layar, cek label setelah pencarian, pesan kegagalan |
| [evidence/e2e_device_phase68_69_2026-10-13.md](evidence/e2e_device_phase68_69_2026-10-13.md) + `.log` | **baru** — bukti E2E 38/38 |
| [evidence/phase68_69_local_verify.txt](evidence/phase68_69_local_verify.txt) | **baru** — bukti reproduksi + validasi lokal |
| [evidence/e2e_struk_pencarian_2026-10-11.md](evidence/e2e_struk_pencarian_2026-10-11.md) | catatan penyelesaian dua pemeriksaan yang dulu GAGAL |

Tidak ada berkas aplikasi Android yang diubah untuk perbaikan ini — APK rilis v2.2 sudah memuat
jalur pencarian global + pelaporan cakupan yang jujur.

---

## 5. Rollback

- **Perbaikan server**: jalankan ulang `supabase/migrations/phase_68_global_customer_search.sql`
  (kembali ke versi lama) atau `drop function public.search_global_customers(text, integer, integer);`
  — aplikasi otomatis memakai jalur ter-scope dan menampilkan label jujur.
- **Perangkat**: `adb install -r` APK sebelumnya, atau turunkan versi seperti biasa. Tidak ada data
  yang diubah oleh migrasi ini.

---

## 6. Sisa pekerjaan / limitasi (jujur)

1. **Kinerja pencarian belum diukur pada dataset produksi.** RPC memakai `ILIKE '%token%'` di
   beberapa kolom tanpa indeks; target P95 ≤2 detik belum dibuktikan. Kandidat optimasi: indeks
   trigram/GiST atau pencarian berbasis kolom ternormalisasi.
2. **Diagnosabilitas di aplikasi.** `searchGlobalCustomers` masih menelan error tanpa mencatat
   jenisnya, dan label "belum aktif di server" dipakai untuk **semua** kegagalan (fungsi tidak ada
   vs jaringan/timeout/401/decode). Disarankan: satu baris `Log.w` berisi kelas + pesan error
   (tanpa token), bedakan `PGRST202/PGRST205` (fungsi belum ada) dari kegagalan sementara, dan
   ulangi sekali setelah sesi disegarkan. Ini butuh build APK baru (R8 ±40 menit) — belum dilakukan
   karena tidak ada perubahan perilaku yang diminta untuk penyelesaian masalah ini.
3. **Cakupan master prompt lain** (redesain Admin Panel, seluruh menu Admin, reset password Biller,
   monitoring GPS, dsb.) dilaporkan pada dokumen terpisah yang sudah ada
   ([ADMIN_PANEL_FINAL_REPORT.md](ADMIN_PANEL_FINAL_REPORT.md),
   [FULL_ADMIN_OPERATIONAL_AUDIT_REPORT.md](FULL_ADMIN_OPERATIONAL_AUDIT_REPORT.md),
   [RESET_PASSWORD_FINAL_REPORT.md](RESET_PASSWORD_FINAL_REPORT.md)); sesi ini memverifikasi jalur
   pencarian/tagihan Biller + integrasi database pencarian global di perangkat.
