-- Phase 28: build-readiness / observability correction
-- Applied to the production Supabase project.
-- Corrects the UUID NULL check in get_production_health and pins report search_path.

create or replace function public.get_production_health()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_customers bigint; v_billings bigint; v_payments bigint;
  v_orphan_billing bigint; v_orphan_payment bigint; v_unassigned bigint;
  v_failed_pipeline bigint; v_failed_scheduler bigint;
  v_period text := to_char(current_date, 'YYYYMM');
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  select upper(coalesce(p.role::text,'')) into v_role from public.profiles p where p.id=v_uid and coalesce(p.active,true)=true;
  if v_role not in ('ADMIN','SUPERVISOR') then raise exception 'FORBIDDEN'; end if;
  select count(*) into v_customers from public.customers;
  select count(*) into v_billings from public.billings;
  select count(*) into v_payments from public.payments;
  select count(*) into v_orphan_billing from public.billings b left join public.customers c on c.id=b.customer_id where c.id is null;
  select count(*) into v_orphan_payment from public.payments p left join public.billings b on b.id=p.billing_id where p.billing_id is not null and b.id is null;
  select count(*) into v_unassigned from public.field_tasks where coalesce(status,'') in ('ASSIGNED','IN_PROGRESS') and assigned_to is null;
  select count(*) into v_failed_pipeline from public.billing_pipeline_runs where period=v_period and status in ('FAILED','COMPLETED_WITH_ERRORS');
  select count(*) into v_failed_scheduler from public.billing_scheduler_runs where period=v_period and status in ('FAILED','ERROR','COMPLETED_WITH_ERRORS');
  return jsonb_build_object('healthy',(v_orphan_billing=0 and v_orphan_payment=0 and v_unassigned=0 and v_failed_pipeline=0 and v_failed_scheduler=0),'checked_at',now(),'customer_count',v_customers,'billing_count',v_billings,'payment_count',v_payments,'orphan_billing',v_orphan_billing,'orphan_payment',v_orphan_payment,'unassigned_active_task',v_unassigned,'pending_sync',0,'current_period',v_period,'failed_pipeline_runs',v_failed_pipeline,'failed_scheduler_runs',v_failed_scheduler);
end;
$$;
revoke all on function public.get_production_health() from public, anon;
grant execute on function public.get_production_health() to authenticated;

alter function public.get_operational_report(text) set search_path = '';
