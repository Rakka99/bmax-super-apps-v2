# Verifikasi RLS `biller_master` — SUPERVISOR Ditolak di Server

Tanggal verifikasi: **2026-11-24**  
Database: Supabase produksi (`supabase-db` di VPS)  
Migration: `supabase/migrations/phase_90_biller_master_rls_admin_only.sql`,
`supabase/migrations/phase_91_ranking_no_biller_master_leak.sql`

## Ringkasan

RLS `biller_master` sebelumnya **mengizinkan SUPERVISOR** membaca, menambah, dan
mengubah baris. Route backoffice sudah ADMIN-only, tetapi itu bukan batas
keamanan: SUPERVISOR masih dapat memanggil PostgREST/Supabase langsung.

Policy server sudah diperketat. Selain akses tabel, RPC ranking yang sebelumnya
mengambil nama dari `biller_master` juga ikut ditutup untuk SUPERVISOR
(phase 91). Setelah migration:

| Identitas | SELECT | INSERT | UPDATE | DELETE |
|---|---:|---:|---:|---:|
| ADMIN | semua baris | ya | ya | ya |
| SUPERVISOR | **0 baris** | **ditolak RLS** | **0 baris** | **0 baris** |
| BILLER | hanya baris `username` miliknya | tidak | tidak | tidak |
| anon | tidak punya grant tabel | tidak | tidak | tidak |

## Bukti sebelum perbaikan

Identitas yang dipakai adalah profil SUPERVISOR aktif `spvsmdk` dengan
`request.jwt.claims` yang sama seperti request API. Perintah dijalankan dengan
`SET LOCAL ROLE authenticated`, yaitu role yang dipakai PostgREST setelah JWT
diverifikasi.

```text
simulated_role = SUPERVISOR
supervisor_readable_rows = 151
UPDATE 1
```

Artinya SUPERVISOR memang bisa membaca 151 baris dan mengubah baris
`biller_master` sebelum policy diperbaiki.

## Bukti setelah perbaikan

### Policy yang sekarang aktif

```text
biller_master_manager_delete | DELETE | authenticated |
  using (current_profile_role() = 'ADMIN')

biller_master_manager_insert | INSERT | authenticated |
  with check (current_profile_role() = 'ADMIN')

biller_master_manager_update | UPDATE | authenticated |
  using (current_profile_role() = 'ADMIN')
  with check (current_profile_role() = 'ADMIN')

biller_master_select_scoped | SELECT | authenticated |
  using (
    current_profile_role() = 'ADMIN'
    OR (
      current_profile_role() = 'BILLER'
      AND lower(btrim(username)) = lower(btrim(current_profile_biller_id()))
    )
  )
```

### Hasil simulasi API

```text
=== SUPERVISOR: SELECT ===
simulated_role = SUPERVISOR
supervisor_readable_rows = 0

=== SUPERVISOR: UPDATE ===
UPDATE 0

=== SUPERVISOR: INSERT ===
ERROR: new row violates row-level security policy for table "biller_master"

=== SUPERVISOR: DELETE ===
DELETE 0

=== ADMIN: SELECT + UPDATE ===
simulated_role = ADMIN
admin_readable_rows = 151
UPDATE 1

=== ADMIN: INSERT + DELETE (rolled back) ===
INSERT 0 1
DELETE 1

=== BILLER: SELECT OWN ROW ===
simulated_role = BILLER
biller_readable_rows = 1
username = 53511.aap
```

Semua DML di atas dijalankan di dalam transaksi dan diakhiri `ROLLBACK`; tidak
ada data yang berubah.

### Grant tabel

```text
role          | SELECT | INSERT | UPDATE | DELETE | TRUNCATE
anon          |   f    |   f    |   f    |   f    |    f
authenticated |   t    |   t    |   t    |   t    |    f
```

`anon` tidak lagi memiliki grant apa pun pada tabel maupun EXECUTE RPC ranking.
`authenticated` tetap memiliki DML yang dibutuhkan backoffice, tetapi RLS
membatasi baris dan operasi sesuai role.

### Celah RPC ranking (phase 91)

`get_operational_biller_rankings()` adalah `SECURITY DEFINER` dan sebelumnya
melakukan join ke `biller_master` tanpa syarat role. Walaupun tabel sudah
tertutup, SUPERVISOR masih bisa memperoleh `biller_master.full_name` lewat RPC.

Sebelum phase 91, untuk biller `53511.sigit` yang tidak punya profil:

```text
SUPERVISOR: rank 54 | name SIGIT JULIAN YUSUF | biller_id 53511.sigit
```

Setelah join dibatasi ke ADMIN:

```text
SUPERVISOR: rank 54 | name 53511.sigit | biller_id 53511.sigit
ADMIN     : rank 54 | name SIGIT JULIAN YUSUF | biller_id 53511.sigit
RPC execute: anon = false, authenticated = true
```

Ranking tetap berfungsi untuk SUPERVISOR, tetapi nama berasal dari `profiles`
atau `biller_id`, bukan dari `biller_master`. ADMIN tetap memakai fallback nama
master.

### Regresi backoffice ADMIN

Halaman `/dashboard/biller-master` dibuka dengan sesi ADMIN nyata setelah
migration:

```text
page = /dashboard/biller-master
rows rendered = 25
pagination = Menampilkan 1–25 dari 151
alert = tidak ada
```

Jadi pengetatan RLS tidak memutus modul Biller Master untuk ADMIN.

## Metode dan batas verifikasi

- Verifikasi memakai identitas role database + klaim JWT, bukan pemeriksaan UI.
  `SET LOCAL ROLE authenticated` dan `set_config('request.jwt.claims', ...)`
  adalah jalur yang sama yang dievaluasi PostgREST saat request API masuk.
- Audit seluruh schema menemukan hanya satu fungsi normal yang membaca
  `biller_master`: `get_operational_biller_rankings(text)` (sudah diperbaiki di
  phase 91). Tidak ada view/materialized view yang membaca tabel ini.
- Percobaan login HTTP langsung sebagai SUPERVISOR memakai kredensial
  provisioning di repo menghasilkan `401`; kredensial tersebut sudah tidak
  berlaku/berubah. Karena itu tidak ada token HTTP SUPERVISOR nyata yang dapat
  dipakai pada putaran ini. Bukti utama adalah evaluasi RLS di atas, bukan
  tombol/menu backoffice.
- Yang diuji: SELECT, INSERT, UPDATE, DELETE untuk SUPERVISOR dan ADMIN,
  grant/EXECUTE `anon`, RPC ranking, dan regresi halaman ADMIN. Tidak ada
  pengujian browser sebagai SUPERVISOR.
- Migration mengubah policy/grant dan definisi RPC ranking; tidak mengubah baris
  `biller_master`.
