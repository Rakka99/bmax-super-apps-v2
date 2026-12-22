-- phase_125 — Index + RPC feed inquiry terbaru untuk dashboard backoffice
--
-- Masalah: query `pitu_inquiry_audit ORDER BY last_queried_at DESC LIMIT 8`
-- melalui PostgREST dengan RLS memicu seq scan 209rb baris karena policy RLS
-- adalah security barrier. Query memakan 3–8+ detik dan terkena
-- statement_timeout (8s) untuk supervisor, sehingga feed inquiry gagal dimuat.
--
-- Solusi:
--   1. Index pada `last_queried_at DESC` agar pembacaan 8 baris terbaru O(1).
--      (Index parsial `WHERE last_queried_at IS NOT NULL` tidak dipilih planner,
--      jadi dipakai index penuh.)
--   2. RPC SECURITY DEFINER yang menerapkan cakupan akses yang sama
--      (global admin / ADMIN-SUPERVISOR per ULP / user biller).

create index if not exists pitu_inquiry_audit_last_queried_idx
  on public.pitu_inquiry_audit (last_queried_at desc);

create or replace function public.app_get_live_inquiry_feed(p_limit integer default 8)
returns table (
  id uuid,
  idpel text,
  period text,
  validation_status text,
  provider_status text,
  provider_amount numeric,
  last_queried_at timestamp with time zone
)
language sql
stable
security definer
set search_path to ''
as $function$
  with me as (
    select
      public.is_global_admin() as global_admin,
      public.current_profile_role() as role,
      public.current_profile_ulp_id() as ulp_id,
      private.current_user_biller_id() as user_biller
    where (select auth.uid()) is not null
  )
  select
    a.id,
    a.idpel,
    a.period,
    a.validation_status,
    a.provider_status,
    a.provider_amount,
    a.last_queried_at
  from public.pitu_inquiry_audit a
  cross join me
  where a.last_queried_at is not null
    and (
      me.global_admin
      or (
        me.role in ('ADMIN', 'SUPERVISOR')
        and private.p124_biller_in_ulp(a.biller_id, me.ulp_id)
      )
      or (
        me.user_biller is not null
        and lower(trim(a.biller_id)) = lower(trim(me.user_biller))
      )
    )
  order by a.last_queried_at desc
  limit greatest(1, least(coalesce(p_limit, 8), 50));
$function$;

revoke all on function public.app_get_live_inquiry_feed(integer) from public;
grant execute on function public.app_get_live_inquiry_feed(integer) to authenticated;
