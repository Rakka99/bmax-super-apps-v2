# SUPERVISOR Tanpa ULP — Staging Test Plan

**Status:** staging plan only. Phase 83 has **not** been applied to the live database and must not be applied to production as part of this review.

**Migration:** `supabase/migrations/phase_83_supervisor_without_ulp_scope.sql`

**Related controls:** `supabase/migrations/phase_81_admin_ulp_scope.sql`, `supabase/migrations/phase_82_backoffice_billing_totals.sql`

## 1. Tujuan

Memastikan `current_admin_ulp_scope() = NULL` tidak lagi berarti akses global untuk SUPERVISOR tanpa assignment ULP.

Hasil yang benar:

- SUPERVISOR tanpa ULP hanya dapat membaca profil dirinya sendiri.
- RPC data yang terkena dampak mengembalikan error `FORBIDDEN_ULP_SCOPE` dengan SQLSTATE `42501`.
- SUPERVISOR dengan ULP, ADMIN global, ADMIN per-ULP, dan BILLER tidak berubah perilakunya.
- Tidak ada perubahan data pelanggan, tagihan, audit, atau assignment ULP.

## 2. Cakupan Migration

Migration mengganti:

1. Policy `profiles_select_self_or_manager`.
2. `public.admin_get_operational_counts(text)`.
3. `public.admin_tagihan_per_wilayah(text)`.
4. `public.admin_tagihan_biller_per_wilayah(text, text)`.
5. `public.admin_list_audit_logs(text, integer, integer)`.
6. `public.search_global_customers(text, integer, integer)` — guard SUPERVISOR; cabang BILLER tetap global.

Migration **tidak** mengubah signature, owner, atau grant `authenticated`. Migration **mencabut** execute `PUBLIC`/`anon` pada RPC yang sebelumnya masih membuka jalur tersebut, dan tidak mengubah data atau policy tabel pelanggan/tagihan.

## 3. Prasyarat Staging

Jangan memakai akun atau data produksi.

- Gunakan project/database staging terpisah.
- Apply hanya ke staging setelah backup:
  ```bash
  psql "$STAGING_DATABASE_URL" -v ON_ERROR_STOP=1 \
    -f supabase/migrations/phase_83_supervisor_without_ulp_scope.sql
  ```
- Backup definisi policy dan function sebelum apply:
  ```sql
  select * from pg_policies
  where schemaname = 'public' and tablename = 'profiles';

  select pg_get_functiondef('public.admin_get_operational_counts(text)'::regprocedure);
  select pg_get_functiondef('public.admin_tagihan_per_wilayah(text)'::regprocedure);
  select pg_get_functiondef('public.admin_tagihan_biller_per_wilayah(text,text)'::regprocedure);
  select pg_get_functiondef('public.admin_list_audit_logs(text,integer,integer)'::regprocedure);
  select pg_get_functiondef('public.search_global_customers(text,integer,integer)'::regprocedure);

  -- pg_get_functiondef does NOT preserve grants; capture them too.
  select p.oid::regprocedure as fn, p.proacl
  from pg_proc p
  join pg_namespace n on n.oid = p.pronamespace
  where n.nspname = 'public'
    and p.proname in (
      'admin_get_operational_counts',
      'admin_tagihan_per_wilayah',
      'admin_tagihan_biller_per_wilayah',
      'admin_list_audit_logs',
      'search_global_customers'
    );
  ```
- Siapkan akun staging nyata berikut:
  - `SUP-NO-ULP`: SUPERVISOR aktif dengan `profiles.ulp_id = NULL`.
  - `SUP-A`: SUPERVISOR aktif dengan ULP A.
  - `ADMIN-GLOBAL`: ADMIN aktif dengan `ulp_id = NULL`.
  - `ADMIN-A`: ADMIN aktif dengan ULP A.
  - `BILLER-A`: BILLER aktif di ULP A.
  - Minimal satu profil staff lain di ULP B untuk uji isolasi.
- Jangan membuat supervisor fiktif di produksi.
- Gunakan JWT/session pengguna nyata, bukan service role, untuk semua pemeriksaan policy/RPC.

## 4. Cara Menjalankan Sebagai Persona

Gunakan pola berikut di psql staging. Ganti UUID dengan user staging.

```sql
begin;
select set_config(
  'request.jwt.claims',
  jsonb_build_object('sub', '<USER_UUID>', 'role', 'authenticated')::text,
  true
);
set local role authenticated;

-- query/function test di sini

rollback;
```

Untuk uji yang memang mengharapkan error, gunakan blok `DO` agar SQLSTATE dapat diperiksa tanpa menghentikan seluruh skrip:

```sql
begin;
select set_config(
  'request.jwt.claims',
  jsonb_build_object('sub', '<USER_UUID>', 'role', 'authenticated')::text,
  true
);
set local role authenticated;

do $$
begin
  perform * from public.admin_tagihan_per_wilayah('202611');
  raise exception 'EXPECTED_FORBIDDEN_ULP_SCOPE_NOT_RAISED';
exception
  when sqlstate '42501' then
    raise notice 'PASS: FORBIDDEN_ULP_SCOPE';
end $$;

rollback;
```

## 5. Test Matrix

### 5.1 Profiles RLS

Jalankan sebagai `SUP-NO-ULP`:

```sql
select id, email, role, ulp_id
from public.profiles
order by email;
```

Expected:
- Hanya satu baris: profil `SUP-NO-ULP` sendiri.
- Query profil `ADMIN-GLOBAL`, `ADMIN-A`, atau `SUP-A` menghasilkan **0 baris**.
- `select count(*) from public.profiles;` = `1`.
- `select count(*) from public.profiles where id <> auth.uid();` = `0`.

Jalankan sebagai `SUP-A`:
- Profil sendiri + profil staff ULP A.
- Profil ULP B tidak terlihat.
- Profil `ADMIN-GLOBAL` (`ulp_id NULL`) dan SUPERVISOR tanpa ULP **tidak terlihat**. Ini penting: `profiles.ulp_id NULL` bukan baris legacy Sumedang untuk role ADMIN/SUPERVISOR.
- Query eksplisit: `select id from public.profiles where id = '<ADMIN-GLOBAL_UUID>';` → **0 baris**.

Jalankan sebagai `ADMIN-GLOBAL`:
- Semua profil staging terlihat, termasuk profil `ADMIN-GLOBAL` dan SUPERVISOR tanpa ULP.

Jalankan sebagai `ADMIN-A`:
- Profil ULP A + dirinya; ULP B tidak terlihat.
- Profil `ADMIN-GLOBAL` dan SUPERVISOR tanpa ULP **tidak terlihat**.

Jika staging memiliki profil BILLER dengan `ulp_id NULL` sebagai baris legacy, pastikan hanya manager ULP Sumedang yang melihatnya; manager ULP lain tidak. Cabang legacy ini sengaja dipertahankan untuk BILLER.

Jalankan sebagai `BILLER-A`:
- Hanya profil sendiri; tidak ada profil staff lain.

### 5.2 RPC Guards

Jalankan sebagai `SUP-NO-ULP`. Semua panggilan harus menghasilkan `FORBIDDEN_ULP_SCOPE` / SQLSTATE `42501`, bukan baris data.

| RPC | Panggilan uji |
|---|---|
| `admin_get_operational_counts` | `select public.admin_get_operational_counts('202611');` |
| `admin_tagihan_per_wilayah` | `select * from public.admin_tagihan_per_wilayah('202611');` |
| `admin_tagihan_biller_per_wilayah` | `select * from public.admin_tagihan_biller_per_wilayah('', '202611');` |
| `admin_list_audit_logs` | `select * from public.admin_list_audit_logs('', 10, 0);` |
| `search_global_customers` | `select * from public.search_global_customers('test', 10, 0);` |

Gunakan `DO` block untuk setiap RPC. Jangan menganggap hasil kosong sebagai lulus: error harus benar-benar terangkat.

### 5.3 SUPERVISOR dengan ULP — Regresi Positif

Sebagai `SUP-A`:

- `admin_get_operational_counts('202611')` berhasil; field pelanggan/tagihan/biller harus cocok dengan ULP A. Field sistem global (`admins_active`, sync, retry, health) adalah perilaku lama dan tidak diubah oleh migration ini.
- `admin_tagihan_per_wilayah('202611')` hanya memuat wilayah pelanggan ULP A.
- `admin_tagihan_biller_per_wilayah('', '202611')` hanya memuat biller yang terkait pelanggan ULP A.
- `admin_list_audit_logs('', 10, 0)` hanya log dengan `ulp_id`/legacy yang setara ULP A.
- `search_global_customers('test', 10, 0)` hanya pelanggan ULP A.

Bandingkan dengan query SQL ber-scope eksplisit, bukan hanya memeriksa bahwa hasil tidak kosong.

### 5.4 ADMIN dan BILLER — Regresi Positif

- `ADMIN-GLOBAL`: hasil RPC tetap global; profiles tetap semua.
- `ADMIN-A`: hasil RPC hanya ULP A; profiles hanya ULP A.
- `BILLER-A`:
  - Login backoffice tetap ditolak.
  - `search_global_customers` tetap berperilaku global sesuai perilaku lama aplikasi mobile.
  - Empat RPC admin (`admin_get_operational_counts`, kedua RPC tagihan, dan `admin_list_audit_logs`) harus tetap menolak BILLER; gunakan `DO` block dan pastikan tidak ada baris hasil. Jangan mengunci assertion ke SQLSTATE `42501` karena penolakan role memakai pesan/errcode lama yang berbeda.

### 5.5 Signature, Volatility, dan Grants

Setelah migration staging diterapkan, jalankan:

```sql
select p.proname,
       pg_get_function_arguments(p.oid) as full_arguments,
       pg_get_function_result(p.oid) as result_type,
       p.provolatile,
       p.prosecdef,
       has_function_privilege('authenticated', p.oid, 'execute') as auth_exec,
       has_function_privilege('anon', p.oid, 'execute') as anon_exec
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname in (
    'admin_get_operational_counts',
    'admin_tagihan_per_wilayah',
    'admin_tagihan_biller_per_wilayah',
    'admin_list_audit_logs',
    'search_global_customers'
  )
order by p.proname, full_arguments;
```

Expected:
- Lima baris function, tanpa duplikasi signature.
- `auth_exec = true` dan `anon_exec = false` untuk semuanya.
- Signature/argument defaults tetap:
  - `admin_get_operational_counts(p_period text DEFAULT NULL)`
  - `admin_tagihan_per_wilayah(p_period text DEFAULT NULL)`
  - `admin_tagihan_biller_per_wilayah(p_wilayah text, p_period text DEFAULT NULL)`
  - `admin_list_audit_logs(p_search text DEFAULT ''::text, p_limit integer DEFAULT 100, p_offset integer DEFAULT 0)`
  - `search_global_customers(p_query text DEFAULT ''::text, p_limit integer DEFAULT 50, p_offset integer DEFAULT 0)`
- Return type tidak berubah; `admin_get_operational_counts` tetap `jsonb`, empat lainnya tetap `TABLE(...)` sesuai definisi phase 81.
- `admin_get_operational_counts`, `admin_list_audit_logs`, dan `search_global_customers` tetap `STABLE`; dua RPC wilayah tetap `VOLATILE`.

### 5.6 Dashboard Backoffice

- Login sebagai `ADMIN-A`, buka `/dashboard`: count, total rupiah, dan periode tampil.
- Login sebagai `SUP-A`: angka mengikuti ULP A.
- Login sebagai `SUP-NO-ULP`: empty state ULP belum ditetapkan; tidak ada count atau total global.
- Pastikan tidak ada error console dan RPC baru `backoffice_billing_totals` tetap berfungsi.

## 6. Expected Results / Pass Gates

Semua harus benar sebelum promosi:

- [ ] `SUP-NO-ULP` melihat tepat satu profil (dirinya).
- [ ] Semua RPC pada 5.2 raise `42501` dan tidak mengembalikan baris.
- [ ] `SUP-A` hanya melihat data ULP A pada profiles dan field data ULP-scoped; field sistem global pada `admin_get_operational_counts` tetap seperti sebelumnya.
- [ ] `SUP-A` dan `ADMIN-A` tidak melihat profil `ADMIN-GLOBAL` atau SUPERVISOR tanpa ULP; baris BILLER legacy `ulp_id NULL` tetap mengikuti mapping Sumedang.
- [ ] ADMIN global dan ADMIN per-ULP tidak berubah.
- [ ] BILLER tetap tidak bisa masuk backoffice dan tetap ditolak oleh empat RPC admin; `search_global_customers` tetap global untuk BILLER.
- [ ] Lima RPC tetap memiliki signature/return type yang sama; `authenticated` execute = true dan `anon` execute = false.
- [ ] Dashboard ADMIN-A dan SUP-A menampilkan angka yang cocok dengan query scoped.
- [ ] Tidak ada perubahan data bisnis selama pengujian.
- [ ] `pg_policies` menunjukkan definisi policy baru setelah apply staging.

## 7. Rollback Staging

1. Hentikan pengujian dan jangan promosi.
2. Pulihkan definisi policy dan function dari backup `pg_get_functiondef`/`pg_policies` yang diambil sebelum apply.
3. `pg_get_functiondef` tidak menyimpan ACL. Jika rollback penuh diperlukan, pulihkan `proacl`/grant yang dicatat sebelumnya; jika rollback hanya untuk mengembalikan bug fungsional, **pertahankan** `PUBLIC`/`anon` execute tetap dicabut.
4. Jalankan `notify pgrst, 'reload schema';`.
5. Ulangi smoke test login dan dashboard.
6. Jangan mengubah atau menghapus data pelanggan/tagihan untuk rollback.

## 8. Production Gate

Phase 83 **belum boleh dijalankan ke produksi** dari tugas ini. Promosi memerlukan:

- hasil test plan staging lengkap,
- review policy dan function definition final,
- jadwal perubahan terpisah,
- backup policy/function produksi,
- smoke test setelah deploy.

Tidak ada deployment, apply database, atau perubahan RLS yang dilakukan oleh tugas ini.
