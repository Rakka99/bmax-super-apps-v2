-- BMAX Phase 42
-- Fix PostGIS geometry cast in operational customer search.
-- The live database stores the geometry type under the extensions schema.

create or replace function public.search_operational_customers(
  p_query text default '',
  p_category text default null,
  p_limit integer default 50,
  p_offset integer default 0
)
returns table(
  server_id uuid,
  id_pelanggan text,
  nama text,
  alamat text,
  tarif text,
  daya integer,
  no_hp text,
  status text,
  biller_id text,
  biller_name text,
  category text,
  bill_amount bigint,
  penalty_amount bigint,
  bill_period text,
  due_date date,
  is_paid boolean,
  latitude double precision,
  longitude double precision,
  rbm_code text
)
language plpgsql
stable
security definer
set search_path to ''
as $$
declare
  v_role text;
  v_biller text;
  v_ulp text;
begin
  if (select auth.uid()) is null then
    raise exception 'Authentication required';
  end if;

  select p.role::text, p.biller_id, p.ulp_id
    into v_role, v_biller, v_ulp
  from public.profiles p
  where p.id = (select auth.uid())
    and p.active = true;

  if v_role is null then
    raise exception 'Profile not found';
  end if;

  if greatest(coalesce(p_limit, 50), 0) > 100 then
    raise exception 'Invalid page size';
  end if;

  return query
  with latest as (
    select distinct on (b.customer_id)
      b.customer_id, b.period, b.total_amount, b.penalty, b.status,
      b.category, b.due_date, b.biller_id, b.rbm_code
    from public.billings b
    order by b.customer_id, b.period desc, b.updated_at desc
  )
  select
    c.id, c.id_pelanggan, c.nama, c.alamat, c.tarif, c.daya, c.no_hp, c.status, c.biller_id,
    coalesce(bm.name, p.full_name, c.biller_id, 'Biller'),
    coalesce(l.category, 'PREVENTIF'),
    coalesce(round(coalesce(l.total_amount, 0) - coalesce(l.penalty, 0))::bigint, 0),
    coalesce(l.penalty, 0)::bigint,
    l.period, l.due_date, (coalesce(l.status, 'UNPAID') = 'PAID'),
    case when c.koordinat is not null
         then extensions.st_y(c.koordinat::extensions.geometry) end,
    case when c.koordinat is not null
         then extensions.st_x(c.koordinat::extensions.geometry) end,
    coalesce(l.rbm_code, c.rbm_code)
  from public.customers c
  left join latest l on l.customer_id = c.id
  left join public.billers bm on bm.username = c.biller_id
  left join public.profiles p on p.biller_id = c.biller_id and p.active = true
  where (
    v_role = 'ADMIN'
    or (v_role = 'SUPERVISOR' and c.ulp_id = v_ulp)
    or (v_role = 'BILLER' and lower(trim(c.biller_id)) = lower(trim(v_biller)))
  )
  and (
    nullif(trim(p_query), '') is null
    or c.id::text ilike '%' || trim(p_query) || '%'
    or c.id_pelanggan ilike '%' || trim(p_query) || '%'
    or c.nama ilike '%' || trim(p_query) || '%'
    or c.alamat ilike '%' || trim(p_query) || '%'
  )
  and (p_category is null or upper(coalesce(l.category, 'PREVENTIF')) = upper(p_category))
  order by c.nama, c.id_pelanggan
  limit greatest(coalesce(p_limit, 50), 1)
  offset greatest(coalesce(p_offset, 0), 0);
end;
$$;

grant execute on function public.search_operational_customers(text, text, integer, integer) to authenticated;
