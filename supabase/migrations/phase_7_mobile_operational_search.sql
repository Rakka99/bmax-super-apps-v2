create or replace function public.search_operational_customers(
  p_query text default '',
  p_category text default null,
  p_limit integer default 50,
  p_offset integer default 0
)
returns table(
  server_id uuid, id_pelanggan text, nama text, alamat text, tarif text, daya integer,
  no_hp text, status text, biller_id text, biller_name text, category text,
  bill_amount bigint, penalty_amount bigint, bill_period text, due_date date,
  is_paid boolean, latitude double precision, longitude double precision, rbm_code text
)
language plpgsql security definer stable set search_path=public
as $$
declare v_role public.user_role; v_profile_biller text; v_username text; v_kode text;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select role,biller_id,username,kode_petugas into v_role,v_profile_biller,v_username,v_kode from public.profiles where id=auth.uid();
  if v_role is null then raise exception 'Profile not found'; end if;
  if p_limit < 1 or p_limit > 100 then raise exception 'Invalid page size'; end if;
  return query
  with assignment as (
    select distinct on (s.idpel) s.idpel,s.username,s.kode_petugas,s.rbm,s.name
    from public.customer_import_staging_v2 s order by s.idpel,s.id desc
  ), latest_bill as (
    select distinct on (b.customer_id) b.customer_id,b.period,b.total_amount,b.penalty,b.status,b.category,b.due_date,b.biller_id,b.rbm_code
    from public.billings b order by b.customer_id,b.period desc,b.updated_at desc
  )
  select c.id,c.id_pelanggan,c.nama,c.alamat,c.tarif,c.daya,c.no_hp,c.status,
    coalesce(lb.biller_id,p.biller_id,a.username,a.kode_petugas),
    coalesce(pm.full_name,p.full_name,a.name),
    coalesce(lb.category,'PREVENTIF'),
    coalesce((coalesce(lb.total_amount,0)-coalesce(lb.penalty,0))::bigint,0),
    coalesce(lb.penalty,0)::bigint,lb.period,lb.due_date,coalesce(lb.status='PAID',false),
    case when c.koordinat is not null then st_y(c.koordinat::geometry) end,
    case when c.koordinat is not null then st_x(c.koordinat::geometry) end,
    coalesce(lb.rbm_code,a.rbm)
  from public.customers c
  left join assignment a on a.idpel=c.id_pelanggan
  left join latest_bill lb on lb.customer_id=c.id
  left join public.profiles p on p.biller_id=coalesce(lb.biller_id,a.username,a.kode_petugas)
  left join public.profiles pm on pm.biller_id=lb.biller_id
  where (v_role in ('ADMIN','SUPERVISOR') or coalesce(lb.biller_id,p.biller_id,a.username,a.kode_petugas)=coalesce(v_profile_biller,v_username,v_kode))
    and (nullif(trim(p_query),'') is null or c.id_pelanggan ilike '%'||trim(p_query)||'%' or c.nama ilike '%'||trim(p_query)||'%' or c.alamat ilike '%'||trim(p_query)||'%' or coalesce(a.rbm,'') ilike '%'||trim(p_query)||'%')
    and (p_category is null or upper(coalesce(lb.category,'PREVENTIF'))=upper(p_category))
  order by c.nama,c.id_pelanggan limit p_limit offset greatest(p_offset,0);
end;
$$;
revoke execute on function public.search_operational_customers(text,text,integer,integer) from anon;
grant execute on function public.search_operational_customers(text,text,integer,integer) to authenticated;
