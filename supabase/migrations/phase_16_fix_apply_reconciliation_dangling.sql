create or replace function public.apply_billing_reconciliation(p_period text)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_updated integer := 0;
  v_skipped integer := 0;
  v_candidates integer := 0;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  select upper(coalesce(role,'')) into v_role from public.user_profiles where id=v_uid and is_active=true limit 1;
  if v_role not in ('ADMIN','SUPERVISOR') then raise exception 'FORBIDDEN'; end if;
  if p_period !~ '^\d{6}$' then raise exception 'INVALID_PERIOD'; end if;

  with candidates as (
    select b.id as billing_id,
           b.customer_id as old_customer_id,
           b.period,
           b.source,
           b.external_reference,
           c.id as new_customer_id,
           split_part(b.external_reference,'-',1) as match_key
    from public.billings b
    left join public.customers c
      on c.id_pelanggan = split_part(b.external_reference,'-',1)
    where b.period=p_period
      and not exists (select 1 from public.customers vc where vc.id=b.customer_id)
  ), exact as (
    select billing_id, old_customer_id, period, source, external_reference, new_customer_id, match_key
    from candidates
    where new_customer_id is not null
  ), upd as (
    update public.billings b
       set customer_id=e.new_customer_id,
           biller_id=(select c.biller_id from public.customers c where c.id=e.new_customer_id)
      from exact e
     where b.id=e.billing_id
     returning b.id, e.old_customer_id, e.new_customer_id, e.period, e.source, e.external_reference, e.match_key
  )
  insert into public.billing_reconciliation_log
    (billing_id, period, source, external_reference, old_customer_id, new_customer_id,
     match_key, match_type, action, status, created_by, notes)
  select u.id, u.period, u.source, u.external_reference, u.old_customer_id, u.new_customer_id,
         u.match_key, 'EXACT_IDPEL', 'RELINK', 'APPLIED', v_uid,
         'Reconciled dangling customer relation to master customer by exact IDPEL'
  from upd u;

  get diagnostics v_updated = row_count;

  select count(*) into v_candidates
  from public.billings b
  where b.period=p_period
    and not exists (select 1 from public.customers c where c.id=b.customer_id);

  v_skipped := v_candidates - v_updated;
  return jsonb_build_object('success',true,'period',p_period,'relinked',v_updated,'skipped',greatest(v_skipped,0),'remaining_orphan',v_candidates);
end;
$$;
revoke all on function public.apply_billing_reconciliation(text) from public, anon;
grant execute on function public.apply_billing_reconciliation(text) to authenticated;
