create or replace function public.get_production_health()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_customers bigint;
  v_billings bigint;
  v_payments bigint;
  v_orphan_billing bigint;
  v_orphan_payment bigint;
  v_unassigned bigint;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  select upper(coalesce(p.role::text,'')) into v_role from public.profiles p where p.id=v_uid and coalesce(p.active,true)=true;
  if v_role not in ('ADMIN','SUPERVISOR') then raise exception 'FORBIDDEN'; end if;

  select count(*) into v_customers from public.customers;
  select count(*) into v_billings from public.billings;
  select count(*) into v_payments from public.payments;
  select count(*) into v_orphan_billing from public.billings b left join public.customers c on c.id=b.customer_id where c.id is null;
  select count(*) into v_orphan_payment from public.payments p left join public.billings b on b.id=p.billing_id where p.billing_id is not null and b.id is null;
  select count(*) into v_unassigned from public.field_tasks where coalesce(status,'') in ('ASSIGNED','IN_PROGRESS') and nullif(trim(coalesce(assigned_to,'')),'') is null;

  return jsonb_build_object(
    'healthy', (v_orphan_billing=0 and v_orphan_payment=0 and v_unassigned=0),
    'checked_at', now(), 'customer_count',v_customers,'billing_count',v_billings,'payment_count',v_payments,
    'orphan_billing',v_orphan_billing,'orphan_payment',v_orphan_payment,'unassigned_active_task',v_unassigned,'pending_sync',0
  );
end;
$$;
revoke all on function public.get_production_health() from public, anon;
grant execute on function public.get_production_health() to authenticated;
