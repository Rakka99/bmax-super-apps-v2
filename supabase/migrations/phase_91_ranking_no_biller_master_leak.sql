-- =============================================================================
-- PHASE 91 — RANKING BILLER: JANGAN BACA biller_master UNTUK SUPERVISOR
-- =============================================================================
-- Latar belakang:
--   phase_90 sudah menutup akses langsung tabel public.biller_master untuk
--   SUPERVISOR. Namun get_operational_biller_rankings() adalah SECURITY DEFINER
--   dan melakukan LEFT JOIN ke biller_master tanpa syarat role. Akibatnya
--   SUPERVISOR masih bisa memperoleh biller_master.full_name lewat RPC.
--
-- Perbaikan:
--   Join biller_master hanya dievaluasi untuk ADMIN. SUPERVISOR dan BILLER
--   memakai nama dari profiles atau biller_id; tidak ada field biller_master
--   yang dikembalikan kepada mereka.
--
--   Fungsi tetap tersedia untuk operasional ADMIN/SUPERVISOR/BILLER, dan tidak
--   mengubah bentuk return type.
-- =============================================================================

begin;

create or replace function public.get_operational_biller_rankings(p_scope text default 'WILAYAH'::text)
returns table(
  rank bigint,
  name text,
  unit_or_wilayah text,
  biller_id text,
  score integer,
  collection_rate numeric,
  total_collected bigint,
  transactions bigint,
  visit_count bigint
)
language sql
stable
security definer
set search_path to 'public'
as $function$
  with stats as (
    select
      coalesce(b.biller_id, '-') as biller_id,
      coalesce(p.full_name, bm.full_name, b.biller_id, 'Biller') as name,
      case when upper(coalesce(p_scope, 'WILAYAH')) = 'ULP'
           then coalesce(c.ulp_id, p.ulp_id, '-')
           else coalesce(p.region_id, '-') end as unit_or_wilayah,
      count(*) as transactions,
      coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0) as total_collected,
      case when sum(b.amount) > 0
           then round(sum(b.amount) filter (where b.status = 'PAID') / sum(b.amount) * 100, 2)
           else 0 end as collection_rate,
      coalesce(v.visit_count, 0) as visit_count
    from public.billings b
    join public.customers c on c.id = b.customer_id
    left join public.profiles p on p.biller_id = b.biller_id and p.active = true
    left join public.biller_master bm
      on public.current_profile_role() = 'ADMIN'
     and bm.username = b.biller_id
     and bm.active = true
    left join lateral (
      select count(*) as visit_count
      from public.field_visits fv
      where fv.biller_id = b.biller_id
    ) v on true
    where exists (
      select 1
      from public.profiles me
      where me.id = auth.uid()
        and me.active = true
        and (
          me.role in ('ADMIN', 'SUPERVISOR')
          or (b.biller_id = me.biller_id and not public.is_shared_supervisor_rbm(b.rbm_code))
        )
    )
    group by b.biller_id, p.full_name, bm.full_name, p.ulp_id, p.region_id,
             c.ulp_id, v.visit_count
  ),
  ranked as (
    select *, row_number() over(
      order by collection_rate desc, total_collected desc, transactions desc
    ) as rn
    from stats
  )
  select rn, name, unit_or_wilayah, biller_id,
         greatest(0, least(100, round(collection_rate)))::int,
         collection_rate, total_collected::bigint, transactions::bigint,
         visit_count::bigint
  from ranked
  order by rn;
$function$;

revoke execute on function public.get_operational_biller_rankings(text) from public, anon;
grant execute on function public.get_operational_biller_rankings(text) to authenticated;

notify pgrst, 'reload schema';

commit;
