-- Phase 101: peta biller -> wilayah operasional untuk Monitoring.
-- Tanjung Sari memakai kolom customers.wilayah; Sumedang Kota memakai
-- profiles.region_id -> regions.name. Satu biller hanya menghasilkan satu baris.

create or replace function public.monitoring_biller_areas()
returns table (biller_id text, area_name text)
language sql
stable
security invoker
set search_path = public
as $$
  with areas as (
    select
      c.biller_id,
      btrim(c.wilayah) as area_name,
      1 as priority
    from public.customers c
    where c.biller_id is not null
      and c.wilayah is not null
      and btrim(c.wilayah) <> ''
    group by c.biller_id, btrim(c.wilayah)

    union all

    select
      p.biller_id,
      r.name as area_name,
      2 as priority
    from public.profiles p
    join public.regions r on r.id::text = p.region_id
    where p.role = 'BILLER'
      and p.biller_id is not null
  )
  select distinct on (biller_id)
    biller_id,
    area_name
  from areas
  order by biller_id, priority
$$;

revoke all on function public.monitoring_biller_areas() from public;
grant execute on function public.monitoring_biller_areas() to authenticated;
grant execute on function public.monitoring_biller_areas() to service_role;
