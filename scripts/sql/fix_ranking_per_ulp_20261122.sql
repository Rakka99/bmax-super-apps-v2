-- ============================================================================
-- fix_ranking_per_ulp_20261122.sql
--
-- Tujuan:
--   1. Peringkat biller dihitung DI DALAM ULP masing-masing (bukan global
--      lintas Sumedang Kota + Tanjung Sari).
--   2. RPC mengembalikan ulp_id + ulp_name agar aplikasi menampilkan ULP yang
--      benar (sebelumnya klien hardcode "UP3 Sumedang").
--   3. app_get_my_biller_rank memakai sumber yang sama (biller_ranking_mv)
--      sehingga peringkat & total biller konsisten dengan leaderboard, termasuk
--      biller yang belum punya tagihan (0 tagihan tetap punya posisi).
--
-- Perubahan hanya pada dua fungsi read-only. Tidak mengubah tabel/RLS/data.
-- Definisi lama disimpan di public.function_backup_20261122.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

-- ---------------------------------------------------------------------------
-- 0. BACKUP DEFINISI LAMA
-- ---------------------------------------------------------------------------
create table if not exists public.function_backup_20261122 (
  proname text not null,
  args text not null,
  def text not null,
  backed_up_at timestamptz not null default now(),
  primary key (proname, args)
);

insert into public.function_backup_20261122 (proname, args, def)
select p.proname,
       pg_get_function_identity_arguments(p.oid),
       pg_get_functiondef(p.oid)
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname in ('app_get_biller_ranking', 'app_get_my_biller_rank')
on conflict (proname, args) do nothing;

-- ---------------------------------------------------------------------------
-- 1. RPC LEADERBOARD — rank per ULP + kolom ULP
--    Return type berubah (2 kolom baru), jadi fungsi harus di-drop dulu.
-- ---------------------------------------------------------------------------
drop function if exists public.app_get_biller_ranking(text);

create function public.app_get_biller_ranking(p_period text default null)
returns table(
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
  unpaid_rptag numeric,
  ulp_id text,
  ulp_name text
)
language sql
stable
security definer
set search_path to ''
as $function$
    with me as (
        select public.current_profile_role()      as role,
               public.current_profile_biller_id() as biller_id,
               public.current_profile_ulp_id()    as ulp_id
    ),
    -- Peringkat pembanding: seluruh biller pada ULP yang sama. Dipakai untuk
    -- sesi BILLER yang hanya boleh menerima barisnya sendiri.
    ulp_ranked as (
        select v.id,
               row_number() over (
                   partition by coalesce(b.ulp_id::text, public.ulp_legacy_id())
                   order by
                       case when v.billing_count > 0
                            then v.paid_count::numeric / v.billing_count
                            else 0 end desc,
                       v.paid_count desc,
                       v.billing_count desc,
                       v.paid_amount desc,
                       upper(trim(v.name)),
                       v.username
               )::integer as ulp_rank
        from public.biller_ranking_mv v
        join public.billers b on b.id = v.id
        where (p_period is null or v.period = p_period)
    ),
    scoped as (
        select v.*,
               coalesce(b.ulp_id::text, public.ulp_legacy_id()) as ulp_id,
               coalesce(u.name, '')                              as ulp_name
        from public.biller_ranking_mv v
        join public.billers b on b.id = v.id
        left join public.ulps u
               on u.id::text = coalesce(b.ulp_id::text, public.ulp_legacy_id())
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
                   when me.role = 'BILLER' then coalesce(ur.ulp_rank, s.rank)
                   else row_number() over (
                       order by
                           case when s.billing_count > 0
                                then s.paid_count::numeric / s.billing_count
                                else 0 end desc,
                           s.paid_count desc,
                           s.billing_count desc,
                           s.paid_amount desc,
                           upper(trim(s.name)),
                           s.username
                   )::integer
               end as display_rank
        from scoped s
        left join ulp_ranked ur on ur.id = s.id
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
        r.unpaid_amount as unpaid_rptag,
        r.ulp_id,
        r.ulp_name
    from ranked r
    order by r.display_rank;
$function$;

alter function public.app_get_biller_ranking(text) owner to supabase_admin;
grant execute on function public.app_get_biller_ranking(text) to authenticated, service_role;
revoke execute on function public.app_get_biller_ranking(text) from anon, public;

-- ---------------------------------------------------------------------------
-- 2. RPC PERINGKAT SAYA — rank + total biller DI DALAM ULP sendiri,
--    memakai sumber yang sama dengan leaderboard (termasuk biller 0 tagihan).
-- ---------------------------------------------------------------------------
create or replace function public.app_get_my_biller_rank(p_period text)
returns table (
    rank            bigint,
    total_billers   bigint,
    billing_count   bigint,
    paid_count      bigint,
    unpaid_count    bigint,
    payment_rate_pct numeric,
    total_rptag     numeric,
    paid_rptag      numeric,
    unpaid_rptag    numeric,
    period          text
)
language sql
stable
security definer
set search_path = public
as $$
    with me as (
        select lower(trim(coalesce(
                   public.current_profile_biller_id(),
                   (select p.biller_id from public.profiles p where p.id = auth.uid())
               ))) as biller_id
    ),
    my_ulp as (
        select coalesce(b.ulp_id::text, public.ulp_legacy_id()) as ulp_id
        from public.billers b
        cross join me
        where lower(trim(b.username)) = me.biller_id
        limit 1
    ),
    scoped as (
        select v.*
        from public.biller_ranking_mv v
        join public.billers b on b.id = v.id
        where (p_period is null or v.period = p_period)
          and coalesce(b.ulp_id::text, public.ulp_legacy_id()) = (select ulp_id from my_ulp)
    ),
    ranked as (
        select s.*,
               row_number() over (
                   order by
                       case when s.billing_count > 0
                            then s.paid_count::numeric / s.billing_count
                            else 0 end desc,
                       s.paid_count desc,
                       s.billing_count desc,
                       s.paid_amount desc,
                       upper(trim(s.name)),
                       s.username
               )::bigint as rnk
        from scoped s
    )
    select
        r.rnk,
        (select count(*)::bigint from ranked)                                        as total_billers,
        r.billing_count,
        r.paid_count,
        r.unpaid_count,
        round(case when r.billing_count > 0
                   then r.paid_count::numeric * 100.0 / r.billing_count else 0 end, 2) as payment_rate_pct,
        r.total_amount,
        r.paid_amount,
        r.unpaid_amount,
        coalesce(p_period, r.period)                                                 as period
    from ranked r, me
    where lower(trim(r.username)) = me.biller_id;
$$;

grant execute on function public.app_get_my_biller_rank(text) to authenticated, service_role;
revoke execute on function public.app_get_my_biller_rank(text) from anon, public;

-- ---------------------------------------------------------------------------
-- 3. VERIFIKASI
-- ---------------------------------------------------------------------------
\echo '=== signature ==='
select p.proname, pg_get_function_identity_arguments(p.oid) as args,
       pg_get_function_result(p.oid) as result
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.proname in ('app_get_biller_ranking','app_get_my_biller_rank')
order by p.proname;

\echo '=== BILLER 53511.haryadi: rank per ULP ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','9adbd484-b9c5-42c6-8961-0ae2af692401','role','authenticated')::text, true);
select rank, username, name, ulp_name, billing_count, paid_count from public.app_get_biller_ranking('202611');
select * from public.app_get_my_biller_rank('202611');
rollback;

\echo '=== BILLER 53511.aap: rank per ULP ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','bb3f79a3-3f19-4277-b6f7-d577a18594c5','role','authenticated')::text, true);
select rank, username, name, ulp_name, billing_count, paid_count from public.app_get_biller_ranking('202611');
select * from public.app_get_my_biller_rank('202611');
rollback;

\echo '=== BILLER 53517.tomi: rank per ULP ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','a6c1cab7-9943-485c-92ef-292f862d5b07','role','authenticated')::text, true);
select rank, username, name, ulp_name, billing_count, paid_count from public.app_get_biller_ranking('202611');
select * from public.app_get_my_biller_rank('202611');
rollback;

\echo '=== ADMIN Sumedang: 1..N dalam ULP ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','18552ac2-27da-4cf0-9f4a-d75cb32cec18','role','authenticated')::text, true);
select count(*) as rows, min(rank) as min_rank, max(rank) as max_rank,
       count(distinct ulp_name) as ulps
from public.app_get_biller_ranking('202611');
rollback;

\echo '=== ADMIN Tanjung: 1..N dalam ULP ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','b9c2452b-ac1a-4ee2-875b-12e59c3699c0','role','authenticated')::text, true);
select count(*) as rows, min(rank) as min_rank, max(rank) as max_rank,
       count(distinct ulp_name) as ulps
from public.app_get_biller_ranking('202611');
rollback;

\echo '=== SUPER ADMIN: semua baris, global rank ==='
begin;
set local role authenticated;
select set_config('request.jwt.claims', json_build_object('sub','0a873d03-4e04-4b22-bf2a-94cf15b7f3d8','role','authenticated')::text, true);
select count(*) as rows, min(rank) as min_rank, max(rank) as max_rank,
       count(distinct ulp_name) as ulps
from public.app_get_biller_ranking('202611');
rollback;

-- Wajib agar PostgREST memuat ulang cache signature fungsi.
notify pgrst, 'reload schema';
