-- =============================================================================
-- PHASE 90 — BILLER MASTER: AKSES TULIS/BACA HANYA ADMIN (RLS SERVER)
-- =============================================================================
-- Masalah yang ditutup:
--   Policy lama mengizinkan SUPERVISOR SELECT, INSERT, dan UPDATE pada
--   public.biller_master. Menyembunyikan route backoffice TIDAK cukup: sesi
--   SUPERVISOR masih dapat memanggil PostgREST/Supabase langsung.
--
-- Kebijakan baru:
--   * ADMIN  : SELECT, INSERT, UPDATE, DELETE.
--   * BILLER : hanya SELECT baris biller_master miliknya sendiri; tidak boleh
--              INSERT/UPDATE/DELETE.
--   * SUPERVISOR: tidak mendapat baris dan tidak dapat menulis.
--   * anon   : tidak memiliki grant tabel.
--
-- Catatan: ini hanya mengubah policy/grant. Tidak mengubah satu baris data
-- biller_master dan tidak menyentuh tabel bisnis lain.
-- =============================================================================

begin;

alter table public.biller_master enable row level security;

-- SELECT: admin semua baris; biller hanya username miliknya; supervisor tidak.
drop policy if exists biller_master_select_scoped on public.biller_master;
create policy biller_master_select_scoped
on public.biller_master
for select
to authenticated
using (
    public.current_profile_role() = 'ADMIN'
    or (
        public.current_profile_role() = 'BILLER'
        and lower(btrim(username)) = lower(btrim(public.current_profile_biller_id()))
    )
);

-- INSERT: hanya admin.
drop policy if exists biller_master_manager_insert on public.biller_master;
create policy biller_master_manager_insert
on public.biller_master
for insert
to authenticated
with check (public.current_profile_role() = 'ADMIN');

-- UPDATE: hanya admin, baik baris lama maupun nilai baru.
drop policy if exists biller_master_manager_update on public.biller_master;
create policy biller_master_manager_update
on public.biller_master
for update
to authenticated
using (public.current_profile_role() = 'ADMIN')
with check (public.current_profile_role() = 'ADMIN');

-- DELETE: hanya admin (dipertahankan eksplisit agar tidak bergantung policy lama).
drop policy if exists biller_master_manager_delete on public.biller_master;
create policy biller_master_manager_delete
on public.biller_master
for delete
to authenticated
using (public.current_profile_role() = 'ADMIN');

-- Least privilege: API anon tidak boleh menyentuh tabel ini. Authenticated
-- tetap mendapat DML yang diperlukan backoffice, tetapi TRUNCATE/REFERENCES/
-- TRIGGER tidak diperlukan dan dicabut.
revoke all on table public.biller_master from anon;
revoke truncate, references, trigger on table public.biller_master from authenticated;
grant select, insert, update, delete on table public.biller_master to authenticated;

notify pgrst, 'reload schema';

commit;
