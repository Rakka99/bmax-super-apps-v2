# Panduan Mengaktifkan Pencarian Pelanggan GLOBAL (phase_68) di Supabase

Pencarian lintas-biller di aplikasi (menu **Info Pelanggan** dan **Tagihan**: satu kata kunci untuk
IDPEL / nama / kode RBM / gardu / tiang / tarif-daya / biller) berjalan lewat satu fungsi database
`public.search_global_customers`. **Selama fungsi itu belum ada di server, aplikasi otomatis jatuh
ke pencarian ter-scope dan menampilkan catatan jujur:**

> "Pencarian global belum aktif di server — hasil hanya mencakup pelanggan Anda"

Kalau di perangkat Anda muncul kalimat itu saat mengetik di kotak pencarian, berarti langkah di
bawah ini yang belum dijalankan. Total waktu ±1 menit. Bersifat **idempotent** (aman diulang) dan
**tidak menyentuh data** — hanya membuat/memperbarui satu fungsi.

## Langkah 0 — Buka SQL Editor
1. Buka https://supabase.com → proyek `pcvzfthpbytrydsvrhtg` → **SQL Editor** (ikon `_`).
2. Klik **New query**. Pastikan memakai role default (postgres/owner), bukan mode anon key.

## Langkah 1 — Jalankan phase_68
1. Buka file [`supabase/migrations/phase_68_global_customer_search.sql`](supabase/migrations/phase_68_global_customer_search.sql),
   **copy seluruh isinya**.
2. Paste ke SQL Editor → **Run** (Ctrl+Enter).
3. **Hasil yang benar:** `Success. No rows returned` (±1 detik).

## Langkah 1b — WAJIB: jalankan perbaikan `phase_69` (geometri & kolom staging)

`phase_68` saja **tidak cukup** — dan kegagalannya tidak terlihat dari pembuatan fungsi.
Badan phase_68 menyebut tipe/fungsi PostGIS **tanpa kualifikasi skema**
(`st_y(c.koordinat::geometry)`) sementara fungsi berjalan dengan `set search_path = public`.
Di database produksi objek PostGIS berada di skema **`extensions`** (catatan `phase_42`),
sehingga **setiap panggilan dari sesi login** gagal:

```text
ERROR:  type "geometry" does not exist
```

Pembuatan fungsi tetap melaporkan `Success` karena PostgreSQL baru memvalidasi badan plpgsql
saat **dijalankan**. Aplikasi menerima kegagalan itu lalu menulis apa adanya
"pencarian global belum aktif di server" — jujur, tetapi menyesatkan tentang sebabnya.

Perbaikan: jalankan [`supabase/migrations/phase_69_fix_global_customer_search_geometry.sql`](supabase/migrations/phase_69_fix_global_customer_search_geometry.sql).
Migrasi itu **mencari sendiri** skema PostGIS dari katalog (tidak menebak `public`/`extensions`),
memeriksa kolom `customer_import_staging_v2` yang benar-benar ada, lalu menjalankan **self-check**:
menguji fungsi sekali sebagai sesi biller tiruan dan **berhenti dengan pesan asli** bila masih gagal
— bukan "Success" palsu.

Hasil yang benar: satu notice + satu tabel laporan:

```text
NOTICE:  phase_69 self-check OK: baris=<N> biller_berbeda=<M>
 skema_geometry | skema_st_y | kolom_staging | rpc_ada
----------------+------------+---------------+---------
 extensions     | extensions | idpel,gardu,… | t
```

Bila `baris = 0` untuk kata kunci `R1`, artinya kata kunci uji tidak cocok dengan data Anda —
bukan kegagalan; uji ulang di perangkat memakai kata kunci milik data Anda.

Bukti reproduksi + validasi pada PostgreSQL lokal (dua tata letak skema):
[evidence/phase68_69_local_verify.txt](evidence/phase68_69_local_verify.txt).

## Langkah 2 — Verifikasi fungsi BENAR-BENAR ada
Jalankan query terpisah berikut. Query ini DILINDUNGI `CASE`: bila fungsi belum ada ia tetap
menghasilkan satu baris dengan `rpc_ada = false` — **bukan error 42883** seperti versi lama
(`has_function_privilege` melempar error "function ... does not exist" saat objeknya belum ada):

```sql
select
  exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname='public' and p.proname='search_global_customers') as rpc_ada,
  case when exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                     where n.nspname='public' and p.proname='search_global_customers')
       then has_function_privilege('authenticated',
              'public.search_global_customers(text, integer, integer)', 'EXECUTE')
       else false end                              as boleh_authenticated,
  coalesce((select p.prosecdef from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname='public' and p.proname='search_global_customers' limit 1), false)
                                                   as security_definer;
```

Ekspektasi: `rpc_ada = true`, `boleh_authenticated = true`, `security_definer = true`.

**Kalau hasilnya `rpc_ada = false`:** Langkah 1 belum terpasang — jalankan isi migrasi dulu,
baru query ini. Jika Anda merasa sudah menjalankan Langkah 1 tetapi tetap `false`, periksa:
proyek yang terbuka harus `pcvzfthpbytrydsvrhtg`, koneksi memakai role **postgres/owner**
(bukan anon), dan baca ulang pesan error Langkah 1 — lalu ulangi Langkah 1.

## Langkah 3 — Muat ulang cache PostgREST (bila perlu)
Bila setelah ±1 menit aplikasi masih menulis "belum aktif", jalankan satu baris ini supaya
PostgREST mengenali fungsi baru tanpa menunggu:

```sql
notify pgrst, 'reload schema';
```

## Langkah 4 — Buktikan di perangkat
1. Buka aplikasi (di perangkat yang sudah terpasang APK terbaru).
2. Buka **Info Pelanggan** → ketik `R1` (kata kunci umum) → kartu hasil harus memuat
   **lebih dari satu nama biller** pada medan `WILKER / BILLER`.
3. Di komputer, jalankan verifikasi otomatis:

   ```bash
   node scripts/e2e_device_search_receipt.mjs
   ```

   Dua pemeriksaan lintas-biller yang tadinya GAGAL harus menjadi PASS:
   - `hasil pencarian memuat pelanggan dari ≥2 biller berbeda (pencarian global aktif)`
   - `tagihan pelanggan biller lain tampil di Tagihan (scope biller dilepas)`

### Alternatif tanpa membuka Dashboard
Bila Anda sudah menyediakan kredensial di `.env` (`SUPABASE_DB_URL=...` atau
`SUPABASE_ACCESS_TOKEN=sbp_...`), langkah 1–3 bisa dilakukan otomatis:

```bash
scripts/apply_phase_68.sh apply     # terapkan + cek objek + reload cache
scripts/apply_phase_68.sh check     # hanya cek objek (read-only)
```

## Catatan keamanan & scope
- Perbaikan `phase_69` juga **idempotent** dan tidak menyentuh data; rollback-nya adalah menjalankan
  ulang `phase_68` (kembali ke versi yang gagal di server) — jadi rollback hanya untuk keadaan darurat.
- Fungsi bersifat `SECURITY DEFINER`, **hanya bisa dipanggil sesi terautentikasi**
  (`anon` dicabut), dan **wajib memakai kata kunci** (tidak bisa dipakai "daftar semua pelanggan").
- Daftar tanpa kata kunci tetap ter-scope seperti sebelumnya — yang melebar hanya pencarian.
  Ini disengaja: biller perlu menemukan pelanggan yang dibayar di lokasi/RBM berbeda.
- Rollback (bila perlu): `drop function public.search_global_customers(text, integer, integer);`
  Aplikasi akan kembali memakai jalur ter-scope yang sudah ada.
