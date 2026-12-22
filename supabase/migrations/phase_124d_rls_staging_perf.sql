-- Phase 124d: optimasi RLS customer_import_staging_v2 (tanpa perubahan data/semantik).
-- Masalah: policy select Phase 124b memanggil helper SECURITY DEFINER per baris
-- (current_user_biller_id(), current_profile_role(), current_profile_ulp_id()) sehingga
-- pencarian token gardu/tiang (ILIKE ... OR ILIKE ...) sebagai authenticated memindai
-- 202.771 baris + 3,2 juta buffer hit (~87 dtk) dan kena statement_timeout PostgREST.
-- Perbaikan: bungkus setiap helper dalam scalar subquery tidak berkorelasi -> InitPlan
-- dievaluasi SEKALI per query; predikat per baris tinggal perbandingan username murah.
-- Semantik akses sama persis dengan policy 124b.
begin;
set local lock_timeout = '3s';
set local statement_timeout = '60s';

drop policy if exists customer_import_staging_select_p124 on public.customer_import_staging_v2;

create policy customer_import_staging_select_p124 on public.customer_import_staging_v2
for select to authenticated
using (
  (select public.is_global_admin())
  or (
    (select private.current_user_biller_id()) is not null
    and lower(trim(coalesce(username, ''))) = lower(trim((select private.current_user_biller_id())))
  )
  or (
    (select public.current_profile_role()) in ('ADMIN', 'SUPERVISOR')
    and private.p124_biller_in_ulp(username, (select public.current_profile_ulp_id()))
  )
);

commit;
