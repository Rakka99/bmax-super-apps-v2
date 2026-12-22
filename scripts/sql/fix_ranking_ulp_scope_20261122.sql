-- ============================================================================
-- fix_ranking_ulp_scope_20261122.sql
--
-- Memperbaiki kebocoran data lintas ULP pada RPC `app_get_biller_ranking`.
--
-- Masalah:
--   RPC SECURITY DEFINER membaca matview `biller_ranking_mv` tanpa filter ULP.
--   Akibatnya ADMIN/SUPERVISOR Sumedang Kota melihat seluruh 149 biller,
--   termasuk 44 biller Tanjung Sari (dan sebaliknya).
--
-- Perbaikan:
--   - ADMIN dengan `ulp_id` terisi  : hanya biller ULP tersebut.
--   - ADMIN dengan `ulp_id` NULL    : semua biller (super admin).
--   - SUPERVISOR                    : hanya biller ULP tersebut.
--   - BILLER                        : hanya baris miliknya, peringkat global.
--   - Peringkat ADMIN/SUPERVISOR dihitung ulang 1..N di dalam ULP agar tidak
--     berlubang setelah baris ULP lain disaring.
--
-- Definisi lama dibackup ke `public.function_backup_20261122`.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS public.function_backup_20261122 (
  proname text NOT NULL,
  args text NOT NULL,
  def text NOT NULL,
  backed_up_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (proname, args)
);

INSERT INTO public.function_backup_20261122 (proname, args, def)
SELECT p.proname,
       pg_get_function_identity_arguments(p.oid),
       pg_get_functiondef(p.oid)
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
  AND p.proname = 'app_get_biller_ranking'
  AND pg_get_function_identity_arguments(p.oid) = 'p_period text'
ON CONFLICT (proname, args) DO NOTHING;

CREATE OR REPLACE FUNCTION public.app_get_biller_ranking(p_period text DEFAULT NULL::text)
RETURNS TABLE(
  rank integer,
  id uuid,
  username text,
  name text,
  code text,
  active boolean,
  period text,
  billing_count bigint,
  paid_count bigint,
  unpaid_count bigint,
  payment_rate_pct numeric,
  preventive_count bigint,
  corrective_count bigint,
  intersection_count bigint,
  total_amount numeric,
  paid_amount numeric,
  unpaid_amount numeric,
  total_rptag numeric,
  paid_rptag numeric,
  unpaid_rptag numeric
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $function$
    with me as (
        select public.current_profile_role()      as role,
               public.current_profile_biller_id() as biller_id,
               public.current_profile_ulp_id()    as ulp_id
    ),
    scoped as (
        select v.*
        from public.biller_ranking_mv v
        join public.billers b on b.id = v.id
        cross join me
        where (p_period is null or v.period = p_period)
          and (
              (
                  me.role in ('ADMIN', 'SUPERVISOR')
                  and (
                      me.ulp_id is null
                      or coalesce(b.ulp_id::text, public.ulp_legacy_id()) = me.ulp_id
                  )
              )
              or (
                  me.role = 'BILLER'
                  and lower(trim(v.username)) = lower(trim(me.biller_id))
              )
          )
    ),
    ranked as (
        select s.*,
               case
                   when me.role in ('ADMIN', 'SUPERVISOR') then
                       row_number() over (
                           order by
                               case
                                   when s.billing_count > 0
                                   then s.paid_count::numeric / s.billing_count
                                   else 0
                               end desc,
                               s.paid_count desc,
                               s.billing_count desc,
                               s.paid_amount desc,
                               upper(trim(s.name)),
                               s.username
                       )::integer
                   else s.rank
               end as display_rank
        from scoped s
        cross join me
    )
    select
        r.display_rank,
        r.id,
        r.username,
        r.name,
        r.code,
        r.active,
        r.period,
        r.billing_count,
        r.paid_count,
        r.unpaid_count,
        r.payment_rate_pct,
        r.preventive_count,
        r.corrective_count,
        r.intersection_count,
        r.total_amount,
        r.paid_amount,
        r.unpaid_amount,
        r.total_amount as total_rptag,
        r.paid_amount  as paid_rptag,
        r.unpaid_amount as unpaid_rptag
    from ranked r
    order by r.display_rank;
$function$;

GRANT EXECUTE ON FUNCTION public.app_get_biller_ranking(text) TO authenticated, service_role;

-- Verifikasi: jumlah baris dan nama per ULP setelah perbaikan.
\pset pager off

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','18552ac2-27da-4cf0-9f4a-d75cb32cec18','role','authenticated')::text,
  true);
select 'SUMEDANG_ADMIN' as siapa, count(*) as baris,
       count(*) filter (where name ilike '%tanjung%') as nama_tanjung
from public.app_get_biller_ranking('202611');
rollback;

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','b9c2452b-ac1a-4ee2-875b-12e59c3699c0','role','authenticated')::text,
  true);
select 'TANJUNG_ADMIN' as siapa, count(*) as baris,
       count(*) filter (where name ilike '%sumedang%') as nama_sumedang
from public.app_get_biller_ranking('202611');
rollback;

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','0a873d03-4e04-4b22-bf2a-94cf15b7f3d8','role','authenticated')::text,
  true);
select 'SUPER_ADMIN' as siapa, count(*) as baris
from public.app_get_biller_ranking('202611');
rollback;
