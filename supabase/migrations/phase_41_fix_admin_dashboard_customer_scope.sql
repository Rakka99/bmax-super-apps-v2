-- BMAX Phase 41
-- Fixes operational dashboard so ADMIN total customers is sourced from
-- public.customers rather than only customers that have a billing row.
-- Also enforces ULP scope for SUPERVISOR and biller scope for BILLER.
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
  select p.role::text as role,
         coalesce(nullif(trim(p.biller_id),''), nullif(trim(p.username),'')) as biller_id,
         p.ulp_id
  from public.profiles p
  where p.id = auth.uid()
    and p.active = true
  limit 1
),
customer_scope as (
  select c.id, c.id_pelanggan
  from public.customers c
  cross join me
  where me.role = 'ADMIN'
     or (me.role = 'SUPERVISOR' and c.ulp_id = me.ulp_id)
     or (me.role = 'BILLER' and lower(trim(c.biller_id)) = lower(trim(me.biller_id)))
),
scoped as (
  select b.*
  from public.billings b
  join customer_scope cs on cs.id = b.customer_id
),
visit_scope as (
  select fv.*
  from public.field_visits fv
  cross join me
  where me.role = 'ADMIN'
     or (me.role = 'SUPERVISOR' and fv.ulp_id = me.ulp_id)
     or (me.role = 'BILLER' and lower(trim(fv.biller_id)) = lower(trim(me.biller_id)))
),
pdil_scope as (
  select pr.id, pr.status
  from public.pdil_records pr
  join customer_scope cs
    on cs.id_pelanggan = pr.id_pelanggan
    or cs.id::text = pr.id_pelanggan
)
select
  (select count(*) from customer_scope),
  count(distinct customer_id) filter (where status='PAID'),
  count(distinct customer_id) filter (where status='UNPAID'),
  coalesce(sum(total_amount),0),
  coalesce(sum(total_amount) filter (where status='PAID'),0),
  coalesce(sum(total_amount) filter (where status='UNPAID'),0),
  case when coalesce(sum(total_amount),0) > 0
       then round(sum(total_amount) filter (where status='PAID') / sum(total_amount) * 100, 2)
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
  (select count(*) from visit_scope),
  (select count(*) from pdil_scope),
  (select count(*) from pdil_scope where status='PENDING')
from scoped;

grant execute on function public.get_operational_dashboard_stats() to authenticated;
