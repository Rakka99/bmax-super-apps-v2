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
  scoped_billings as (
    select b.*
    from public.billings b, me
    where me.role = 'ADMIN'
       or (me.role = 'SUPERVISOR' and b.ulp_id = me.ulp_id)
       or (me.role = 'BILLER' and b.biller_id = me.biller_id)
  )
  select
    coalesce((select count(*) from public.customers c, me where me.role = 'ADMIN' or (me.role = 'SUPERVISOR' and c.ulp_id = me.ulp_id) or (me.role = 'BILLER' and c.biller_id = me.biller_id)), 0),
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
    coalesce((select count(*) from public.field_visits fv, me where me.role = 'ADMIN' or (me.role = 'SUPERVISOR' and fv.ulp_id = me.ulp_id) or (me.role = 'BILLER' and fv.biller_id = me.biller_id)), 0),
    coalesce((select count(*) from public.pdil_records pr, me where me.role in ('ADMIN','SUPERVISOR') or pr.verified_by = auth.uid()), 0),
    coalesce((select count(*) from public.pdil_records pr, me where pr.status='PENDING' and (me.role in ('ADMIN','SUPERVISOR') or pr.verified_by = auth.uid())), 0)
  from scoped_billings right join me on true;
$$;

revoke execute on function public.get_operational_dashboard_stats() from public, anon;
grant execute on function public.get_operational_dashboard_stats() to authenticated;
