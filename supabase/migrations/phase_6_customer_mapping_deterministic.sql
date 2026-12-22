-- Deterministic version of refresh_master_customers after resolving ambiguous
-- username/kode_petugas mappings. The live project received this migration.
create or replace function public.refresh_master_customers()
returns table(source_rows bigint, upserted_rows bigint, unmatched_billers bigint)
language plpgsql security definer set search_path=public as $$
begin
  with src as (
    select distinct on (trim(s.idpel))
      trim(s.idpel) idpel,
      coalesce(nullif(trim(s.name),''),'') name,
      coalesce(nullif(trim(s.tariff),''),'') tariff,
      coalesce(s.power_va,0) power_va,
      nullif(trim(s.username),'') username,
      nullif(trim(s.kode_petugas),'') kode_petugas,
      nullif(trim(s.rbm),'') rbm
    from public.customer_import_staging_v2 s
    where s.idpel is not null and trim(s.idpel)<>''
    order by trim(s.idpel), s.id desc
  ), mapped as (
    select src.*,
      coalesce(
        (select p.biller_id from public.profiles p
         where p.role='BILLER' and p.active=true
           and (p.username=src.username or p.kode_petugas=src.kode_petugas)
         order by case when p.kode_petugas=src.kode_petugas then 0 else 1 end,
                  p.updated_at desc nulls last limit 1),
        (select b.code from public.billers b
         where b.active=true and (b.username=src.username or b.code=src.kode_petugas)
         order by case when b.code=src.kode_petugas then 0 else 1 end,
                  b.created_at desc limit 1)
      ) mapped_biller_id,
      (select p.ulp_id from public.profiles p
       where p.role='BILLER' and p.active=true
         and (p.username=src.username or p.kode_petugas=src.kode_petugas)
       order by case when p.kode_petugas=src.kode_petugas then 0 else 1 end,
                p.updated_at desc nulls last limit 1) mapped_ulp_id
    from src
  )
  insert into public.customers(id_pelanggan,nama,alamat,tarif,daya,no_hp,status,biller_id,ulp_id,rbm_code)
  select idpel,name,'',tariff,power_va,null,'ACTIVE',mapped_biller_id,mapped_ulp_id,rbm
  from mapped
  on conflict(id_pelanggan) do update set
    nama=excluded.nama,tarif=excluded.tarif,daya=excluded.daya,
    biller_id=coalesce(excluded.biller_id,public.customers.biller_id),
    ulp_id=coalesce(excluded.ulp_id,public.customers.ulp_id),
    rbm_code=excluded.rbm_code,updated_at=now();

  return query
  select
    (select count(*) from public.customer_import_staging_v2 where idpel is not null and trim(idpel)<>''),
    (select count(*) from public.customers),
    (select count(*) from public.customer_import_staging_v2 s
     where s.idpel is not null and trim(s.idpel)<>''
       and not exists (
         select 1 from public.profiles p
         where p.role='BILLER' and p.active=true
           and (p.username=trim(s.username) or p.kode_petugas=trim(s.kode_petugas))
       ));
end $$;
