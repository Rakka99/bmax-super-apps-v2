create or replace function public.get_operational_dashboard_stats()
returns table(
  total_customers bigint,
  paid_customers bigint,
  unpaid_customers bigint,
  total_amount numeric,
  paid_amount numeric,
  unpaid_amount numeric,
  collection_rate numeric,
  preventif_count bigint,
  preventif_amount numeric,
  preventif_paid numeric,
  korektif_count bigint,
  korektif_amount numeric,
  korektif_paid numeric,
  irisan_count bigint,
  irisan_amount numeric,
  irisan_paid numeric,
  visit_count bigint,
  pdil_count bigint,
  pending_pdil_count bigint
)
language sql
stable
security definer
set search_path = public
as $$
  with me as (
    select p.role::text as role, p.biller_id, p.ulp_id, p.region_id
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1
  ),
  scoped as (
    select b.*
    from public.billings b, me
    where me.role in ('ADMIN','SUPERVISOR')
       or (me.role = 'BILLER' and b.biller_id = me.biller_id)
  )
  select
    count(distinct customer_id),
    count(distinct customer_id) filter (where status = 'PAID'),
    count(distinct customer_id) filter (where status = 'UNPAID'),
    coalesce(sum(total_amount),0),
    coalesce(sum(total_amount) filter (where status='PAID'),0),
    coalesce(sum(total_amount) filter (where status='UNPAID'),0),
    case when coalesce(sum(total_amount),0) > 0
      then round((sum(total_amount) filter (where status='PAID')) / sum(total_amount) * 100, 2)
      else 0 end,
    count(*) filter (where category='PREVENTIF'),
    coalesce(sum(total_amount) filter (where category='PREVENTIF'),0),
    coalesce(sum(total_amount) filter (where category='PREVENTIF' and status='PAID'),0),
    count(*) filter (where category='KOREKTIF'),
    coalesce(sum(total_amount) filter (where category='KOREKTIF'),0),
    coalesce(sum(total_amount) filter (where category='KOREKTIF' and status='PAID'),0),
    count(*) filter (where category='IRISAN'),
    coalesce(sum(total_amount) filter (where category='IRISAN'),0),
    coalesce(sum(total_amount) filter (where category='IRISAN' and status='PAID'),0),
    (select count(*) from public.field_visits fv where me.role in ('ADMIN','SUPERVISOR') or fv.biller_id = me.biller_id),
    (select count(*) from public.pdil_records pr where me.role in ('ADMIN','SUPERVISOR') or pr.verified_by = auth.uid()),
    (select count(*) from public.pdil_records pr where pr.status='PENDING' and (me.role in ('ADMIN','SUPERVISOR') or pr.verified_by = auth.uid()))
  from scoped, me;
$$;

create or replace function public.get_operational_biller_rankings(p_scope text default 'WILAYAH')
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
set search_path = public
as $$
  with stats as (
    select
      coalesce(b.biller_id, '-') as biller_id,
      coalesce(p.full_name, bm.full_name, b.biller_id, 'Biller') as name,
      case when upper(coalesce(p_scope,'WILAYAH')) = 'ULP'
           then coalesce(p.ulp_id, '-')
           else coalesce(p.region_id, '-') end as unit_or_wilayah,
      count(*) as transactions,
      coalesce(sum(b.total_amount) filter (where b.status='PAID'),0) as total_collected,
      case when sum(b.total_amount) > 0
        then round(sum(b.total_amount) filter (where b.status='PAID') / sum(b.total_amount) * 100, 2)
        else 0 end as collection_rate,
      coalesce(v.visit_count,0) as visit_count
    from public.billings b
    left join public.profiles p on p.biller_id = b.biller_id and p.active = true
    left join public.biller_master bm on bm.kode_petugas = b.biller_id and bm.active = true
    left join lateral (
      select count(*) as visit_count
      from public.field_visits fv
      where fv.biller_id = b.biller_id
    ) v on true
    where exists (
      select 1 from public.profiles me
      where me.id = auth.uid() and me.active=true
        and (me.role in ('ADMIN','SUPERVISOR') or b.biller_id = me.biller_id)
    )
    group by b.biller_id,p.full_name,p.ulp_id,p.region_id,bm.full_name,v.visit_count
  ), ranked as (
    select *, row_number() over(order by collection_rate desc, total_collected desc, transactions desc) as rn
    from stats
  )
  select rn, name, unit_or_wilayah, biller_id,
         greatest(0, least(100, round(collection_rate)))::int,
         collection_rate, total_collected::bigint, transactions::bigint, visit_count::bigint
  from ranked
  order by rn;
$$;

revoke execute on function public.get_operational_dashboard_stats() from public, anon;
revoke execute on function public.get_operational_biller_rankings(text) from public, anon;
grant execute on function public.get_operational_dashboard_stats() to authenticated;
grant execute on function public.get_operational_biller_rankings(text) to authenticated;

-- Enable realtime delivery for operational tables. Duplicate additions are ignored.
do $$
begin
  if not exists (select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='billings') then
    alter publication supabase_realtime add table public.billings;
  end if;
  if not exists (select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='payments') then
    alter publication supabase_realtime add table public.payments;
  end if;
  if not exists (select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='field_visits') then
    alter publication supabase_realtime add table public.field_visits;
  end if;
  if not exists (select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='pdil_records') then
    alter publication supabase_realtime add table public.pdil_records;
  end if;
end $$;
