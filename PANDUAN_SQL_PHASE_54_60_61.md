# Panduan Menjalankan phase_54, phase_60, phase_61 di Supabase SQL Editor

Semua file bersifat **read-only terhadap data & struktur** (tanpa CREATE/ALTER/DROP TABLE, tanpa ubah RLS, tanpa ubah data tagihan) dan **idempotent** (aman dijalankan berulang). Total waktu ±2 menit.

## Langkah 0 — Buka SQL Editor
1. Buka https://supabase.com → proyek Anda → **SQL Editor** (ikon `_` di sidebar kiri).
2. Klik **New query** (atau **+**). Pastikan koneksi memakai role default (postgres/owner) — jangan mode "anon key".
3. Jalankan **berurutan**: 54 → 60 → 61 (54 memulihkan GRANT yang dipakai leaderboard & panel diagnostik; 60 menegaskan saldo/KPI server = RPTAG; 61 menambah fungsi peringkat diri sendiri).

---

## Langkah 1 — phase_54 (perbaikan GRANT ranking)
1. Buka file `supabase/migrations/phase_54_biller_ranking_grant_fix.sql`, **copy seluruh isinya**.
2. Paste ke SQL Editor → klik **Run** (Ctrl+Enter).
3. **Hasil yang benar:** `Success. No rows returned` (±1 detik). Jika ada baris kosong/notices, itu normal.

**Verifikasi (opsional, query terpisah):**
```sql
select grantee, privilege_type from information_schema.role_view_grants
where table_schema='public' and table_name='biller_ranking';

select
  has_function_privilege('authenticated','public.app_get_biller_ranking(text)','EXECUTE') as ranking_ok,
  has_function_privilege('authenticated','public.app_get_my_biller_rank(text)','EXECUTE')  as peringkat_ok;
```
Ekspektasi: ada baris `authenticated | SELECT` untuk view `biller_ranking`, dan kedua kolom boolean = `true`.
(Catatan: `peringkat_ok` baru `true` setelah langkah 3.)

---

## Langkah 2 — phase_60 (saldo/KPI = RPTAG di server)
1. Buka `supabase/migrations/phase_60_saldo_rptag_daily_trend.sql`, copy **seluruh isi**.
2. Paste → **Run**.
3. **Hasil yang benar:** `Success. No rows returned`. File ini melakukan `DROP FUNCTION IF EXISTS` + `CREATE FUNCTION` (wajib, karena kolom return berubah) dan `CREATE OR REPLACE` untuk stats — tanpa menyentuh tabel/data.
4. Jangan khawatir bila muncul notice "depends on objects" — normal setelah DROP+CREATE.

**Verifikasi (opsional):**
```sql
SELECT position('total_rptag' in prosrc) > 0 AS versi_baru
FROM pg_proc WHERE proname='get_billing_daily_trend';

SELECT date_val, unpaid_rptag, unpaid_amount FROM public.get_billing_daily_trend(
  date_trunc('month', now() AT TIME ZONE 'Asia/Jakarta') AT TIME ZONE 'Asia/Jakarta',
  now())
ORDER BY date_val DESC LIMIT 3;
```
Ekspektasi: `versi_baru = true`; `unpaid_rptag` = angka saldo dashboard (RPTAG saja); `unpaid_amount` lebih besar karena memuat denda — dan **tidak lagi dipakai** sebagai dasar saldo.

---

## Langkah 3 — phase_61 (PERINGKAT SAYA)
1. Buka `supabase/migrations/phase_61_biller_self_rank.sql`, copy **seluruh isi**.
2. Paste → **Run**.
3. **Hasil yang benar:** `Success. No rows returned`.

**⚠️ Verifikasi di SQL Editor BERSIFAT TERBATAS:**
```sql
select * from public.app_get_my_biller_rank(to_char(now() at time zone 'Asia/Jakarta','YYYYMM'));
```
Hasil **0 baris itu NORMAL** — di SQL Editor Anda bukan sesi biller (`auth.uid()` null → fungsi tidak mengembalikan baris apa pun, **bukan error**). Fungsi terpasang benar jika query ini selesai tanpa error "function does not exist". Verifikasi angka asli dilakukan di app (Langkah 4).

---

## Langkah 4 — Verifikasi di app (device)
Setelah ketiga file sukses dijalankan, beri tahu saya ("sudah dijalankan") — saya akan langsung verifikasi lewat ADB. Yang akan saya cek:

1. **Panel diagnostik** (SyncScreen): buka Dashboard → banner → **BUKA SINKRONISASI** (atau menu Sinkronisasi) → panel harus **5/5 OK**:
   - `ranking_biller` → "N biller pada periode 202609" (bukan lagi "Gagal di server")
   - `peringkat_saya` → "Peringkat X dari Y biller"
2. **Menu Laporan (Ranking)**: kartu **PERINGKAT SAYA** menampilkan "Peringkat X dari Y" dengan badge SAYA — bukan "—".
3. **Logcat** `BMAX-RANKING`: tidak ada lagi "RPC gagal; cadangan agregat 1 biller"; leaderboard memuat biller sesungguhnya.

Kalau ingin cek mandiri dulu: restart app → buka Laporan. Bila PERINGKAT SAYA masih "—", screenshot panel diagnostik di SyncScreen dan kirim ke saya.

## Bila ada error saat Run
- `permission denied` → pastikan bukan mode anon; pakai SQL Editor biasa (role postgres).
- `function does not exist` (di verifikasi phase_61) → file belum tereksekusi; jalankan ulang Langkah 3.
- `cannot change return type of existing function` (phase_60) → tidak akan muncul karena file sudah pakai DROP+CREATE; bila muncul, berarti file lama yang di-paste — pastikan copy isi file terbaru.

---

# LANGKAH TAMBAHAN — phase_62 (WAJIB bila masih 3/5 OK)

Setelah phase_54/60/61 dijalankan, panel diagnostik **masih 3/5 OK**. Hasil audit langsung ke REST
API proyek yang dipakai aplikasi (`pcvzfthpbytrydsvrhtg.supabase.co`):

| RPC | Hasil server | Arti |
|---|---|---|
| `app_get_biller_ranking` | **401** `42501 permission denied for view biller_ranking` | Fungsi ADA & tereksekusi; **hak SELECT ke view-nya hilang** |
| `app_get_my_biller_rank` | **404** `PGRST202 … no matches in schema cache` | Fungsinya **tidak ada** di proyek ini |

Pembanding yang memisahkan dua kemungkinan itu: di proyek yang sama,
`get_operational_dashboard_stats` mengembalikan **42501 permission denied for FUNCTION** (fungsi ada,
grant kurang) — sedangkan `app_get_my_biller_rank` mengembalikan **PGRST202 not found** (fungsi tidak ada).

Kesimpulan: `phase_54` **tidak berefek** (penjaganya memakai `information_schema.views`, yang tidak
melihat *materialized view* dan terfilter hak akses role → blok GRANT dilewati tanpa error), dan
`phase_61` **tidak pernah benar-benar terpasang** di proyek ini (kemungkinan besar SQL-nya dijalankan
di proyek Supabase yang berbeda, atau yang tereksekusi hanya sebagian teks di SQL Editor).

## Yang harus dijalankan

1. Buka file **`supabase/migrations/phase_62_biller_ranking_access_and_rank_fix.sql`**, copy **seluruh isinya**.
2. Di Supabase, pastikan proyek yang terbuka adalah **`pcvzfthpbytrydsvrhtg`** (bandingkan dengan nama
   proyek di `local.properties`/`.env`). Kalau salah proyek, semua perbaikan tidak akan berpengaruh ke app.
3. SQL Editor → **New query** → tempel seluruh isi → **Run** (jangan menyeleksi sebagian teks).

## Hasil yang benar

- **LANGKAH 1** — baris sidik jari: `billing_202609 = 1281`, `lunas_202609 = 1078`, `belum_202609 = 203`
  (angka yang sama dengan yang dilihat aplikasi). **Kalau jauh berbeda → proyek yang terbuka SALAH.**
- **LANGKAH 2** — NOTICE `LANGKAH 2 OK: public.biller_ranking (relkind=v|m, owner=…) -> GRANT SELECT …`
- **LANGKAH 3** — NOTICE `LANGKAH 3 OK: public.app_get_my_biller_rank(text) tersedia …`
- **LANGKAH 4** — semua kolom boolean **true**, `jenis_objek` = `v` atau `m`.

Kalau muncul error merah `public.biller_ranking TIDAK ADA di database ini.` → Anda sedang di proyek yang salah
(atau view-nya memang belum pernah dibuat di proyek itu). Kirimkan pesannya ke saya.

## Setelah selesai

Beri tahu saya ("phase_62 sudah") — saya verifikasi ulang dari sisi server (REST harus berubah dari
401/404 menjadi sukses) lalu lewat ADB: panel diagnostik **5/5 OK** dan kartu **PERINGKAT SAYA**
menampilkan nomor asli.
