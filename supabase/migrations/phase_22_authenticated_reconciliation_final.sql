-- Phase 22: authenticated reconciliation hardening
create or replace function public.apply_billing_reconciliation(p_period text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_candidates bigint := 0;
  v_relinked bigint := 0;
  v_skipped bigint := 0;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  if p_period is null or p_period !~ '^\d{6}$' then raise exception 'INVALID_PERIOD'; end if;

  select upper(coalesce(p.role::text,'')) into v_role
  from public.profiles p
  where p.id = v_uid and p.active = true
  limit 1;

  if v_role not in ('ADMIN','SUPERVISOR') then raise exception 'FORBIDDEN'; end if;

  with candidates as (
    select b.id as billing_id,
           b.customer_id as old_customer_id,
           b.biller_id as old_biller_id,
           c.id as new_customer_id,
           c.biller_id as new_biller_id,
           split_part(coalesce(b.external_reference,''), '-', 1) as idpel,
           b.external_reference
    from public.billings b
    join public.customers c
      on c.id_pelanggan = split_part(coalesce(b.external_reference,''), '-', 1)
    left join public.customers current_c
      on current_c.id = b.customer_id
    where b.period = p_period
      and (b.customer_id is null or current_c.id is null)
  ),
  unique_candidates as (
    select c.*
    from candidates c
    where not exists (
      select 1 from public.customers c2
      where c2.id_pelanggan = c.idpel
      group by c2.id_pelanggan
      having count(*) > 1
    )
  ),
  updated as (
    update public.billings b
       set customer_id = u.new_customer_id,
           biller_id   = u.new_biller_id,
           updated_at  = now()
      from unique_candidates u
     where b.id = u.billing_id
    returning b.id, u.old_customer_id, u.new_customer_id,
              u.old_biller_id, u.new_biller_id,
              u.external_reference
  )
  insert into public.billing_reconciliation_log
    (billing_id, period, source, external_reference,
     old_customer_id, new_customer_id, match_key, match_type,
     action, status, created_by, created_at, notes)
  select u.id, p_period, 'AUTHENTICATED_APPLY', u.external_reference,
         u.old_customer_id, u.new_customer_id,
         split_part(coalesce(u.external_reference,''), '-', 1),
         'EXACT_IDPEL', 'RELINK', 'APPLIED', v_uid, now(),
         'Phase 22 authenticated reconciliation'
    from updated u;

  get diagnostics v_relinked = row_count;

  select count(*) into v_candidates
  from public.billings b
  left join public.customers current_c on current_c.id = b.customer_id
  join public.customers c
    on c.id_pelanggan = split_part(coalesce(b.external_reference,''), '-', 1)
  where b.period = p_period
    and (b.customer_id is null or current_c.id is null);

  select count(*) into v_skipped
  from public.billings b
  left join public.customers current_c on current_c.id = b.customer_id
  where b.period = p_period
    and (b.customer_id is null or current_c.id is null);

  return jsonb_build_object(
    'success', true,
    'period', p_period,
    'candidates', v_candidates + v_relinked,
    'relinked', v_relinked,
    'skipped', v_skipped
  );
end;
$$;

revoke execute on function public.apply_billing_reconciliation(text) from public, anon;
grant execute on function public.apply_billing_reconciliation(text) to authenticated;
