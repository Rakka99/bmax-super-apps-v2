# Bmax Backoffice — Matriks Izin & Rencana RLS

**Status:** draft desain, belum diterapkan. DDL staging lengkap ada di 5.7, tetapi belum dijalankan. Tidak ada perubahan tabel, policy, RPC, atau deployment pada dokumen ini.

**Sumber konteks:** schema dan policy Supabase live per 16 November 2026.

---

## 1. Ringkasan keputusan

- Backoffice hanya untuk role **ADMIN** dan **SUPERVISOR**. **BILLER tidak boleh masuk backoffice.**
- **ADMIN global** (`profiles.ulp_id = NULL`) dapat melihat semua ULP.
- **ADMIN per-ULP** (`profiles.ulp_id` terisi) hanya melihat ULP-nya.
- **SUPERVISOR** hanya melihat ULP yang tercatat di `profiles.ulp_id`; tanpa assignment berarti tidak ada data, bukan global.
- Aplikasi Android/Backoffice memakai **publishable/anon key + session pengguna**. **Service role key tidak boleh ada di Next.js.**
- RLS adalah batas keamanan terakhir. Penyembunyian menu di UI bukan pengganti policy.
- Fase pertama backoffice sebaiknya **read-only** untuk pelanggan, tagihan, pembayaran, dan ringkasan. Aksi tulis memakai RPC/server action dengan audit, bukan update tabel langsung dari browser.

### Kondisi akun saat ini

| Role | Aktif | Catatan |
|---|---:|---|
| ADMIN | 3 | 1 global, 2 admin per-ULP |
| SUPERVISOR | 0 | Belum ada akun supervisor nyata |
| BILLER | 145 | Di luar backoffice |

Karena belum ada supervisor aktif, seluruh pengujian E2E supervisor harus memakai akun supervisor nyata di staging. Jangan membuat akun supervisor fiktif di produksi.

---

## 2. Definisi scope

Helper yang sudah ada di Supabase:

| Helper | Fungsi |
|---|---|
| `public.current_profile_role()` | Role profile aktif dari `auth.uid()` |
| `public.current_profile_ulp_id()` | ULP profile aktif |
| `public.current_admin_ulp_scope()` | ULP untuk ADMIN/SUPERVISOR; `NULL` untuk admin global |
| `public.current_profile_biller_id()` | Biller milik profile |
| `public.ulp_legacy_id()` | ULP default untuk baris legacy tanpa `ulp_id` |

Aturan scope yang direkomendasikan:

```text
role       = current_profile_role()
adminScope = current_admin_ulp_scope()
superScope = current_profile_ulp_id()
rowScope   = coalesce(row.ulp_id, ulp_legacy_id())

ADMIN global      : adminScope IS NULL                  -> semua baris
ADMIN per-ULP     : rowScope = adminScope               -> ULP sendiri
SUPERVISOR        : superScope IS NOT NULL
                    AND rowScope = superScope            -> ULP sendiri
BILLER            : row.biller_id = profile.biller_id   -> biller sendiri
```

Catatan penting:

- Baris legacy dengan `ulp_id NULL` dianggap **Sumedang Kota** melalui `ulp_legacy_id()`. Ini keputusan sementara; backfill ULP lama masih ditunda.
- **Pengecualian `profiles`:** `profiles.ulp_id NULL` milik ADMIN global atau SUPERVISOR tanpa assignment, bukan baris legacy Sumedang. Hanya profil BILLER dengan `ulp_id NULL` yang boleh memakai mapping legacy; manager scoped tidak boleh melihat profil ADMIN global/SUPERVISOR tanpa ULP.
- Jangan memberi supervisor scope global saat `ulp_id` kosong. Hasil yang benar adalah **0 baris**.
- `sync_jobs.metadata.ulp` berisi kode ULP 5 digit, sedangkan `profiles.ulp_id` berupa UUID. Jangan membandingkan keduanya secara langsung.

---

## 3. Matriks izin backoffice

Legenda:

- **G** = semua ULP (hanya ADMIN global)
- **S** = hanya ULP sendiri
- **R** = read-only
- **RPC** = aksi terkontrol melalui RPC/server action, bukan tulis tabel langsung
- **—** = tidak boleh

### 3.1 Matriks per modul

| Modul / aksi | ADMIN global | ADMIN per-ULP | SUPERVISOR | Catatan |
|---|---|---|---|---|
| Ringkasan operasional | G, R | S, R | S, R | KPI dan tren mengikuti scope RLS |
| Pelanggan — daftar/detail | G, R | S, R | S, R | Fase 1 read-only |
| Pelanggan — export | G | S | S | CSV tidak boleh memuat ULP lain |
| Pelanggan — koreksi data | RPC | RPC | RPC | Lewat RPC dengan audit; bukan update tabel langsung |
| Tagihan — daftar/detail | G, R | S, R | S, R | Termasuk status, kategori, periode |
| Tagihan — export | G | S | S | Scope periode + ULP |
| Tagihan — ubah nominal/status | RPC | RPC | — | Hanya koreksi resmi dengan alasan dan audit; supervisor mengajukan, admin mengeksekusi |
| Pembayaran — daftar | G, R | S, R | S, R | Tabel pembayaran saat ini kosong |
| Field visit / GPS — lihat | G, R | S, R | S, R | **Policy saat ini belum membatasi manager per ULP** |
| Field visit — tambah/ubah | G | S | S | Lewat RPC/RLS yang sudah diperketat |
| Field visit — hapus | G | S | — | Hapus hanya admin, dengan audit |
| PDIL — lihat | G, R | S, R | S, R | Scope melalui pelanggan/ULP |
| PDIL — approve/reject | G | S | S | Supervisor hanya PDIL di ULP-nya |
| Audit log — lihat | G, R | S, R | S, R | Saat ini manager bisa melihat lintas ULP; perlu diperketat |
| Audit log — tulis | sistem | sistem | sistem | Append-only melalui RPC; tidak ada edit/hapus |
| Sinkronisasi — lihat job | G, R | — | — | Job global; scoped admin belum punya penanda ULP yang aman |
| Sinkronisasi — jalankan/retry | G, RPC | — | — | Hanya admin global |
| Import billing/master | G, RPC | — | — | Termasuk upload dan validasi |
| Pengguna — direktori staff | G, R | S, R | S, R | Supervisor boleh melihat staff ULP-nya |
| Pengguna — ubah role/aktif | G, RPC | S, RPC | — | Admin tidak boleh mengubah role menjadi lebih tinggi dari dirinya |
| Pengaturan sistem/config | G, RPC | — | — | Config global bukan operasi admin per-ULP |
| Profil sendiri | G | S | S | Semua staff boleh melihat profil sendiri |
| Masuk backoffice | Ya | Ya | Ya | BILLER ditolak |

### 3.2 Matriks aksi tulis

| Aksi | ADMIN global | ADMIN per-ULP | SUPERVISOR |
|---|---|---|---|
| Membuat/mengubah pelanggan | RPC + audit | RPC + audit | RPC + audit |
| Menghapus pelanggan | Ya | Hanya ULP sendiri | Tidak |
| Mengubah tagihan operasional | RPC + audit | RPC + audit | Tidak |
| Menghapus tagihan | Ya | Hanya ULP sendiri | Tidak |
| Menyetujui PDIL | Ya | Hanya ULP sendiri | Hanya ULP sendiri |
| Mengubah field visit | Ya | Hanya ULP sendiri | Hanya ULP sendiri |
| Menjalankan sinkronisasi | Ya | Tidak | Tidak |
| Import master | Ya | Tidak | Tidak |
| Mengubah config global | Ya | Tidak | Tidak |
| Mengelola pengguna | Ya | Hanya ULP sendiri | Tidak |
| Export data | Semua ULP | ULP sendiri | ULP sendiri |

**Keputusan minimum yang disarankan:** untuk backoffice versi pertama, semua aksi tulis di atas **belum diekspos di UI**, kecuali tombol operasional yang sudah memiliki RPC aman. Ini meminimalkan risiko sebelum policy baru diuji.

---

## 4. Kondisi RLS saat ini

RLS sudah aktif pada 15 tabel operasional, termasuk:

`profiles`, `billers`, `biller_master`, `customers`, `billings`, `payments`, `field_visits`, `pdil_records`, `audit_logs`, `sync_jobs`, `sync_error_logs`, `system_configuration`, `pitu_inquiry_audit`, `billing_import_batches`, `billing_import_rows`.

### 4.1 Yang sudah sesuai arah

| Tabel | Kondisi saat ini |
|---|---|
| `customers` | SELECT/UPDATE/INSERT dibatasi ADMIN (global/ULP) dan SUPERVISOR ULP; BILLER hanya biller sendiri |
| `billings` | Sama seperti customers; DELETE hanya ADMIN |
| `payments` | SELECT mengikuti scope ULP/biller |
| `profiles` | SELECT self atau manager dalam scope; UPDATE hanya ADMIN |
| `billers` | SELECT mengikuti scope ULP |
| `biller_master` | Phase 90: ADMIN penuh; BILLER hanya SELECT baris sendiri; SUPERVISOR 0 baris dan tidak dapat INSERT/UPDATE/DELETE. Phase 91 juga menghapus pembacaan nama master dari RPC ranking untuk SUPERVISOR. Bukti di `BILLER_MASTER_RLS_VERIFICATION.md`. |
| `pitu_inquiry_audit` | SELECT scoped melalui policy phase 79 |
| `sync_jobs` / `sync_error_logs` | Hanya ADMIN |

### 4.2 Celah yang harus ditutup sebelum modul terkait dibuka

| Tabel / area | Celah | Rencana |
|---|---|---|
| `field_visits` | Policy SELECT/INSERT membolehkan **semua** ADMIN/SUPERVISOR, belum memfilter ULP | Ganti dengan scope ULP; pertahankan cabang BILLER |
| `pdil_records` | SELECT/UPDATE memakai `private.is_manager()` global, belum cek ULP pelanggan | Scope melalui `customers.ulp_id`; supervisor hanya ULP sendiri |
| `audit_logs` | SELECT `private.is_manager()` global atau user sendiri | Scope `audit_logs.ulp_id`; append-only tetap |
| `billing_import_batches` / `rows` | SELECT manager global; supervisor dapat melihat import lintas ULP | Batasi ke ADMIN global; supervisor dan admin per-ULP tidak diberi akses sampai ada kolom ULP |
| `sync_jobs` | ADMIN-only, tetapi admin per-ULP saat ini dapat melihat job global | Jangan tampilkan ke admin per-ULP sampai job punya penanda ULP yang dapat dipercaya |
| `system_configuration` | Authenticated dapat membaca semua config aktif (`is_active=true`) | Audit pemakaian Android terlebih dahulu; untuk backoffice jangan tampilkan config di UI. Perketat policy hanya setelah dampak aplikasi diketahui |

---

## 5. Rencana RLS

### 5.1 Prinsip

1. **Satu aturan scope** untuk semua tabel baru: ADMIN global, ADMIN per-ULP, SUPERVISOR ULP, BILLER biller.
2. Gunakan helper yang sudah ada; jangan menaruh logika role panjang berulang di setiap policy.
3. Policy `SELECT` staff memakai scope ULP. Policy tulis harus lebih sempit daripada policy baca.
4. **Jangan memakai `USING (true)`** untuk tabel operasional.
5. **Jangan memakai service role** di server Next.js untuk membaca data pengguna. Anon key + session + RLS.
6. View untuk backoffice harus `security_invoker = true` agar RLS tabel ikut berlaku. Jika memakai RPC `SECURITY DEFINER`, lakukan pemeriksaan role dan scope secara eksplisit di dalam fungsi.
7. Semua fungsi `SECURITY DEFINER` memakai `SET search_path = ''`, schema-qualified, dan `REVOKE ALL FROM PUBLIC, anon`.
8. RLS tidak menyembunyikan kolom. Untuk kolom sensitif, gunakan view/RPC dengan proyeksi terbatas.

### 5.2 Helper scope yang diusulkan

Ini draft; **belum dijalankan**.

```sql
create or replace function public.backoffice_can_access_ulp(p_ulp text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select case public.current_profile_role()
    when 'ADMIN' then
      public.current_admin_ulp_scope() is null
      or coalesce(p_ulp, public.ulp_legacy_id()) = public.current_admin_ulp_scope()
    when 'SUPERVISOR' then
      public.current_profile_ulp_id() is not null
      and coalesce(p_ulp, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    else false
  end
$$;

revoke all on function public.backoffice_can_access_ulp(text) from public, anon;
grant execute on function public.backoffice_can_access_ulp(text) to authenticated;
```

Catatan: helper hanya untuk staff. Cabang BILLER tetap ditulis terpisah di policy agar perilaku aplikasi mobile tidak berubah.

### 5.3 Contoh policy `field_visits`

> **Catatan:** snippet 5.3–5.5 adalah ilustrasi. DDL staging lengkap ada di **5.7**; gunakan 5.7 untuk migrasi dan jangan menjalankan kedua versi.

```sql
drop policy if exists field_visits_select on public.field_visits;

create policy field_visits_select
on public.field_visits
for select
to authenticated
using (
  public.backoffice_can_access_ulp(ulp_id)
  or (
    public.current_profile_role() = 'BILLER'
    and biller_id = public.current_profile_biller_id()
  )
);
```

Policy INSERT/UPDATE/DELETE disamakan dengan scope ini, dengan DELETE hanya ADMIN. Supervisor mempertahankan akses operasional ke ULP-nya, bukan global.

### 5.4 Contoh policy `pdil_records`

`pdil_records` tidak memiliki `ulp_id`; scope diambil dari pelanggan.

```sql
drop policy if exists pdil_records_select_scoped on public.pdil_records;

create policy pdil_records_select_scoped
on public.pdil_records
for select
to authenticated
using (
  submitted_by = (select auth.uid())
  or verified_by = (select auth.uid())
  or exists (
    select 1
    from public.customers c
    where c.id_pelanggan = pdil_records.id_pelanggan
      and public.backoffice_can_access_ulp(c.ulp_id)
  )
);
```

Update/approve harus melalui RPC yang memeriksa role dan ULP pelanggan, bukan update tabel langsung.

### 5.5 Contoh policy `audit_logs`

`audit_logs` sudah memiliki `ulp_id`; gunakan kolom itu agar log tidak bocor lintas ULP.

```sql
drop policy if exists audit_select_manager on public.audit_logs;

create policy audit_select_scoped
on public.audit_logs
for select
to authenticated
using (
  user_id = (select auth.uid())
  or public.backoffice_can_access_ulp(ulp_id)
);
```

- Insert hanya dari RPC/trigger; tidak ada UPDATE/DELETE untuk client.
- Baris legacy dengan `ulp_id NULL` mengikuti `ulp_legacy_id()`; admin global tetap melihat semua.

### 5.6 Policy tabel lain

| Tabel | Rencana |
|---|---|
| `customers` / `billings` | Pertahankan scope yang sudah ada. Backoffice fase 1 hanya SELECT. Jika policy tulis akan diperketat, lakukan setelah audit pemakaian Android karena supervisor saat ini punya policy INSERT/UPDATE langsung |
| `profiles` | SELECT self + staff dalam scope; UPDATE hanya ADMIN dalam scope. Supervisor tidak boleh update |
| `billers` | SELECT staff scope; UPDATE hanya ADMIN. Saat ini belum ada policy UPDATE langsung, jadi gunakan RPC admin |
| `payments` | SELECT scope; tidak ada write dari backoffice |
| `pitu_inquiry_audit` | Pertahankan phase 79; jangan buka kembali `USING (true)` |
| `sync_jobs` / `sync_error_logs` | ADMIN global saja pada fase 1. Scoped admin/supervisor tidak ditampilkan |
| `billing_import_batches` / `rows` | ADMIN global saja; supervisor dan admin per-ULP tidak diberi akses sampai ada kolom ULP |
| `system_configuration` | Audit dampak Android sebelum mengubah. Backoffice tidak menampilkan config; jangan menambah akses baru |

### 5.7 DDL staging lengkap (SELECT/INSERT/UPDATE/DELETE)

> **JANGAN APPLY KE DATABASE DARI TUGAS INI.** Blok di bawah adalah draft migrasi untuk staging. Jalankan hanya setelah backup policy dan persetujuan review. Jangan menjalankan snippet 5.3–5.5 bersamaan dengan blok ini.
>
> **Prasyarat:** helper `public.backoffice_can_access_ulp(text)` dari 5.2 sudah dibuat, di-grant ke `authenticated`, dan sudah diuji. Semua tabel target sudah memiliki RLS enabled; DDL ini hanya mengganti policy. Jika `pg_class.relrowsecurity` bernilai false untuk salah satu tabel, hentikan migrasi. Semua blok memakai satu transaksi per tabel; hentikan migrasi jika satu blok gagal.

| Tabel | SELECT | INSERT | UPDATE | DELETE |
|---|---|---|---|---|
| `field_visits` | staff scope ULP atau biller sendiri | staff scope ULP atau biller sendiri | staff scope ULP | ADMIN scope ULP |
| `pdil_records` | pemilik record, biller pelanggan, atau staff scope ULP | submitter/verifier + pelanggan dalam scope | ADMIN/SUPERVISOR scope ULP | ditolak (restrictive) |
| `audit_logs` | log sendiri atau staff scope ULP | log sendiri | ditolak (restrictive) | ditolak (restrictive) |
| `billing_import_batches` | ADMIN global | ADMIN global | ADMIN global | ditolak (restrictive) |
| `billing_import_rows` | ADMIN global | ADMIN global | ADMIN global | ditolak (restrictive) |

#### 5.7.1 `field_visits` — scope ULP, BILLER tetap memiliki akses sendiri

```sql
begin;

drop policy if exists field_visits_select on public.field_visits;
drop policy if exists field_visits_insert on public.field_visits;
drop policy if exists field_visits_update on public.field_visits;
drop policy if exists field_visits_delete on public.field_visits;

-- SELECT: staff hanya ULP-nya; BILLER hanya biller sendiri.
create policy field_visits_select
on public.field_visits
for select
to authenticated
using (
  public.backoffice_can_access_ulp(ulp_id)
  or (
    (select public.current_profile_role()) = 'BILLER'
    and lower(trim(both from biller_id)) = lower(trim(both from public.current_profile_biller_id()))
  )
);

-- INSERT: supervisor/admin dalam scope; BILLER hanya biller sendiri.
-- Tidak ada cabang manager global tanpa ULP.
create policy field_visits_insert
on public.field_visits
for insert
to authenticated
with check (
  (
    (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
    and public.backoffice_can_access_ulp(ulp_id)
  )
  or (
    (select public.current_profile_role()) = 'BILLER'
    and lower(trim(both from biller_id)) = lower(trim(both from public.current_profile_biller_id()))
  )
);

-- UPDATE: hanya staff dalam scope; BILLER tidak mengubah field visit langsung.
create policy field_visits_update
on public.field_visits
for update
to authenticated
using (
  (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
  and public.backoffice_can_access_ulp(ulp_id)
)
with check (
  (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
  and public.backoffice_can_access_ulp(ulp_id)
);

-- DELETE: ADMIN global/scoped sesuai ULP; supervisor tidak boleh menghapus.
create policy field_visits_delete
on public.field_visits
for delete
to authenticated
using (
  (select public.current_profile_role()) = 'ADMIN'
  and public.backoffice_can_access_ulp(ulp_id)
);

commit;
```

**Catatan integritas `field_visits`:** DDL ini memakai `field_visits.ulp_id`. Pastikan aplikasi/RPC menurunkan ULP dari pelanggan dan trigger menolak `ulp_id` yang tidak cocok dengan `customers.ulp_id`; jika tidak, scope baris dapat diakali. Alternatif yang lebih ketat adalah join ke `customers.id` di policy.

#### 5.7.2 `pdil_records` — scope melalui pelanggan/ULP

```sql
begin;

drop policy if exists pdil_records_select_scoped on public.pdil_records;
drop policy if exists pdil_records_insert_self on public.pdil_records;
drop policy if exists pdil_records_update_scoped on public.pdil_records;
drop policy if exists pdil_records_delete_admin on public.pdil_records;
drop policy if exists pdil_records_delete_denied on public.pdil_records;

-- SELECT: pemilik record, biller pemilik pelanggan, atau staff dalam ULP pelanggan.
create policy pdil_records_select_scoped
on public.pdil_records
for select
to authenticated
using (
  submitted_by = (select auth.uid())
  or verified_by = (select auth.uid())
  or exists (
    select 1
    from public.customers c
    where c.id_pelanggan = pdil_records.id_pelanggan
      and (
        public.backoffice_can_access_ulp(c.ulp_id)
        or (
          (select public.current_profile_role()) = 'BILLER'
          and lower(trim(both from c.biller_id)) = lower(trim(both from public.current_profile_biller_id()))
        )
      )
  )
);

-- INSERT: pengirim/verifier adalah user aktif dan pelanggan berada dalam scope-nya.
create policy pdil_records_insert_self
on public.pdil_records
for insert
to authenticated
with check (
  (
    submitted_by = (select auth.uid())
    or verified_by = (select auth.uid())
  )
  and exists (
    select 1
    from public.customers c
    where c.id_pelanggan = pdil_records.id_pelanggan
      and (
        (
          (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
          and public.backoffice_can_access_ulp(c.ulp_id)
        )
        or (
          (select public.current_profile_role()) = 'BILLER'
          and lower(trim(both from c.biller_id)) = lower(trim(both from public.current_profile_biller_id()))
        )
      )
  )
);

-- UPDATE: hanya ADMIN/SUPERVISOR dalam ULP pelanggan. Approval normal lewat RPC.
create policy pdil_records_update_scoped
on public.pdil_records
for update
to authenticated
using (
  (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
  and exists (
    select 1
    from public.customers c
    where c.id_pelanggan = pdil_records.id_pelanggan
      and public.backoffice_can_access_ulp(c.ulp_id)
  )
)
with check (
  (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
  and exists (
    select 1
    from public.customers c
    where c.id_pelanggan = pdil_records.id_pelanggan
      and public.backoffice_can_access_ulp(c.ulp_id)
  )
);

-- DELETE: tidak diekspos di backoffice; PDIL disimpan untuk audit.
-- Restrictive policy membuat penolakan eksplisit walaupun kelak ada policy permissive.
create policy pdil_records_delete_denied
on public.pdil_records
as restrictive
for delete
to authenticated
using (false);

commit;
```

#### 5.7.3 `audit_logs` — read scoped, append-only

```sql
begin;

drop policy if exists audit_select_manager on public.audit_logs;
drop policy if exists audit_insert_authenticated on public.audit_logs;
drop policy if exists audit_select_scoped on public.audit_logs;
drop policy if exists audit_insert_scoped on public.audit_logs;
drop policy if exists audit_update_denied on public.audit_logs;
drop policy if exists audit_delete_denied on public.audit_logs;

-- SELECT: user boleh melihat log sendiri; staff hanya log dalam ULP-nya.
create policy audit_select_scoped
on public.audit_logs
for select
to authenticated
using (
  user_id = (select auth.uid())
  or public.backoffice_can_access_ulp(ulp_id)
);

-- INSERT: client hanya boleh menulis log untuk dirinya sendiri.
-- Event yang mencatat user lain harus ditulis oleh RPC SECURITY DEFINER.
create policy audit_insert_scoped
on public.audit_logs
for insert
to authenticated
with check (
  user_id = (select auth.uid())
);

-- Audit log bersifat append-only. Restrictive policy eksplisit menolak
-- UPDATE/DELETE walaupun kelak ada policy permissive baru yang tidak sengaja.
create policy audit_update_denied
on public.audit_logs
as restrictive
for update
to authenticated
using (false)
with check (false);

create policy audit_delete_denied
on public.audit_logs
as restrictive
for delete
to authenticated
using (false);

commit;
```

**Penting untuk penulis audit:** RPC/trigger yang menulis `audit_logs` harus mengisi `ulp_id`. Baris dengan `ulp_id NULL` akan dipetakan ke ULP legacy (Sumedang Kota), sehingga supervisor ULP lain tidak dapat melihatnya. Perbaiki penulis audit sebelum mengandalkan laporan audit per-ULP.

#### 5.7.4 `billing_import_batches` dan `billing_import_rows` — global admin saja

Kedua tabel belum memiliki `ulp_id`; karena itu **ADMIN per-ULP tidak diberi akses** sampai ada kolom scope yang dapat dipercaya. Worker/import server memakai service role dan tidak terpengaruh policy ini.

```sql
begin;

drop policy if exists billing_import_batches_select_scoped on public.billing_import_batches;
drop policy if exists billing_import_batches_insert_manager on public.billing_import_batches;
drop policy if exists billing_import_batches_select_global_admin on public.billing_import_batches;
drop policy if exists billing_import_batches_insert_global_admin on public.billing_import_batches;
drop policy if exists billing_import_batches_update_global_admin on public.billing_import_batches;
drop policy if exists billing_import_batches_delete_denied on public.billing_import_batches;

create policy billing_import_batches_select_global_admin
on public.billing_import_batches
for select
to authenticated
using (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_batches_insert_global_admin
on public.billing_import_batches
for insert
to authenticated
with check (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_batches_update_global_admin
on public.billing_import_batches
for update
to authenticated
using (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
)
with check (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_batches_delete_denied
on public.billing_import_batches
as restrictive
for delete
to authenticated
using (false);

-- Rows mengikuti batch; tidak ada akses supervisor atau admin per-ULP.
drop policy if exists billing_import_rows_select_scoped on public.billing_import_rows;
drop policy if exists billing_import_rows_select_global_admin on public.billing_import_rows;
drop policy if exists billing_import_rows_insert_global_admin on public.billing_import_rows;
drop policy if exists billing_import_rows_update_global_admin on public.billing_import_rows;
drop policy if exists billing_import_rows_delete_denied on public.billing_import_rows;

create policy billing_import_rows_select_global_admin
on public.billing_import_rows
for select
to authenticated
using (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_rows_insert_global_admin
on public.billing_import_rows
for insert
to authenticated
with check (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_rows_update_global_admin
on public.billing_import_rows
for update
to authenticated
using (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
)
with check (
  (select public.current_profile_role()) = 'ADMIN'
  and (select public.current_admin_ulp_scope()) is null
);

create policy billing_import_rows_delete_denied
on public.billing_import_rows
as restrictive
for delete
to authenticated
using (false);

commit;
```

#### 5.7.5 Urutan migrasi staging

Jangan menjalankan semua blok sekaligus. Urutan ini memungkinkan satu tabel dihentikan tanpa memengaruhi tabel lain.

1. **Preflight staging** — pastikan koneksi ke project staging, bukan produksi. Simpan snapshot policy dan schema:
   ```bash
   pg_dump --schema-only --table=public.field_visits \
     --table=public.pdil_records --table=public.audit_logs \
     --table=public.billing_import_batches --table=public.billing_import_rows \
     "$STAGING_DATABASE_URL" > rls-policy-before.sql
   ```
2. **Helper 5.2** — buat `backoffice_can_access_ulp(text)`, grant ke `authenticated`, lalu uji dengan admin global, admin per-ULP, supervisor, dan biller tanpa mengubah policy lain.
3. **5.7.1 `field_visits`** — jalankan blok, lalu uji SELECT/INSERT/UPDATE/DELETE per persona sebelum lanjut.
4. **5.7.2 `pdil_records`** — jalankan blok, lalu uji pengajuan biller, pembacaan supervisor, approval RPC, dan penolakan lintas ULP.
5. **5.7.3 `audit_logs`** — jalankan blok, lalu pastikan UPDATE/DELETE ditolak dan log lintas ULP tidak terlihat.
6. **5.7.4 billing import** — jalankan blok, lalu pastikan hanya admin global dapat membaca/menulis; worker service role tetap dapat import.
7. **Regresi aplikasi** — uji login dan alur BILLER, SUPERVISOR, ADMIN di Android/staging; cek tidak ada error RLS baru.
8. **Backoffice read-only** — baru sambungkan halaman ringkasan ke tabel/view ber-RLS. Jangan mengaktifkan aksi tulis sebelum semua uji lolos.
9. **Produksi** — dijadwalkan terpisah setelah signoff staging; bukan bagian dari tugas ini.

**Rollback per tabel:** gunakan snapshot policy, `DROP POLICY` nama baru, lalu `CREATE POLICY` definisi lama. Jangan mengubah data pelanggan/tagihan/import untuk rollback.

---

## 6. Pola akses dari Next.js

- Server Component/Route Handler membuat Supabase client dari cookie session (`@supabase/ssr`), lalu query tabel atau view.
- `proxy.ts` hanya memeriksa sesi. Pemeriksaan role tetap di server (`requireStaff`) dan RLS.
- Ringkasan operasional sebaiknya memakai **view `security_invoker`** atau RPC dengan scope eksplisit, misalnya:
  - `backoffice_summary(period)` untuk KPI;
  - `backoffice_customer_page(...)`;
  - `backoffice_billing_page(...)`.
- Untuk query langsung, RLS otomatis menyaring baris; jangan menambahkan filter ULP dari query string yang bisa dimanipulasi sebagai satu-satunya kontrol.
- Export harus memakai query yang sama dengan tampilan (scope RLS), bukan query terpisah yang lebih luas.
- Service role hanya boleh dipakai worker/engine di server terpisah, bukan backoffice.

---

## 7. Rencana pengujian

Gunakan akun nyata di staging:

1. **ADMIN global** — melihat data semua ULP.
2. **ADMIN per-ULP** — hanya data ULP sendiri; operasi global ditolak.
3. **SUPERVISOR** — hanya ULP sendiri; tanpa assignment menghasilkan 0 baris.
4. **BILLER** — login backoffice ditolak; data hanya biller sendiri jika memakai API mobile.

Checklist:

- [ ] Anon tanpa login mendapat 401/0 baris untuk tabel privat.
- [ ] Supervisor tidak dapat membaca customers/billings/field visits/PDIL/audit dari ULP lain.
- [ ] Scoped admin tidak dapat membaca ULP lain.
- [ ] `INSERT`/`UPDATE`/`DELETE` di luar scope mendapat error RLS.
- [ ] KPI ringkasan cocok dengan count/sum query ber-scope.
- [ ] Export tidak memuat baris di luar scope.
- [ ] BILLER dan aplikasi Android tidak mengalami regresi.
- [ ] `sync_jobs`, `system_configuration`, `billing_import_*` tidak terekspos ke role yang salah.
- [ ] Audit insert dengan `user_id` milik pengguna lain ditolak; event lintas user hanya lewat RPC `SECURITY DEFINER`.
- [ ] Admin per-ULP dan supervisor ditolak dari `billing_import_*`; hanya admin global yang dapat membaca/menulis.
- [ ] Perubahan policy diuji di staging dengan JWT pengguna nyata, bukan service role.

---

## 8. Urutan implementasi yang disarankan

1. Setujui matriks ini dan tentukan apakah ADMIN per-ULP boleh melihat sinkronisasi.
2. Buat akun supervisor nyata di staging; jangan mengarang akun produksi.
3. Backup definisi policy lama (`pg_policies`) dan terapkan helper + policy scope di staging dalam transaksi; gunakan DDL lengkap di 5.7.
4. Uji empat persona di atas, termasuk cross-ULP dan write denial.
5. Implementasikan halaman ringkasan read-only di backoffice menggunakan RLS/view.
6. Regresi aplikasi Android untuk role BILLER dan SUPERVISOR.
7. Setelah signoff, terapkan ke produksi bertahap. Deployment belum termasuk dalam tugas ini.

### Rollback

- Simpan definisi policy sebelum perubahan.
- Helper baru dapat di-drop setelah policy yang memakainya dikembalikan.
- Jangan menghapus data atau mengubah `ulp_id` untuk rollback.

---

## 9. Keputusan yang masih terbuka

1. Apakah ADMIN per-ULP boleh melihat status sinkronisasi ULP-nya? Saat ini `sync_jobs` belum punya kolom `ulp_id` yang setara dengan `profiles.ulp_id`.
2. Apakah supervisor boleh melakukan koreksi pelanggan/tagihan langsung, atau hanya mengajukan ke admin?
3. Apakah `system_configuration` yang aktif memang boleh dibaca semua authenticated? Ini perlu audit pemakaian Android sebelum policy dipersempit.
4. Kapan backfill `ulp_id` legacy akan dilakukan? Sampai saat itu, baris `NULL` dianggap Sumedang Kota.

---

## 10. Ringkasan satu baris

**ADMIN global mengelola semua ULP; ADMIN per-ULP dan SUPERVISOR hanya ULP-nya; SUPERVISOR tidak mengelola user/sync/config; BILLER tidak masuk backoffice; semua pembatasan ditegakkan di RLS dan RPC, bukan hanya di UI.**
