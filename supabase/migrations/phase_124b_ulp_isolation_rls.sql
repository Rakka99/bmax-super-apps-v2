-- Phase 124b: lock backup/log tables, rewrite cross-ULP permissive RLS policies
-- Rollback-safe: RLS enable + REVOKE + policy replace only. No data changes.

-- ---------------------------------------------------------------------------
-- 0. Helper predicates (private schema; SECURITY DEFINER to avoid recursive RLS)
-- ---------------------------------------------------------------------------
create or replace function private.p124_customer_in_ulp(p_customer_id uuid, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where c.id = p_customer_id
      and p_ulp is not null
      and coalesce(c.ulp_id, public.ulp_legacy_id()) = p_ulp
  )
$$;

create or replace function private.p124_customer_in_ulp_by_idpel(p_idpel text, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where lower(trim(c.id_pelanggan)) = lower(trim(coalesce(p_idpel, '')))
      and p_ulp is not null
      and coalesce(c.ulp_id, public.ulp_legacy_id()) = p_ulp
  )
$$;

create or replace function private.p124_customer_owned_by_biller(p_customer_id uuid, p_biller text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where c.id = p_customer_id
      and nullif(btrim(coalesce(p_biller, '')), '') is not null
      and lower(trim(c.biller_id)) = lower(trim(p_biller))
      and not public.is_shared_supervisor_rbm(c.rbm_code)
  )
$$;

create or replace function private.p124_customer_owned_by_biller_idpel(p_idpel text, p_biller text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where lower(trim(c.id_pelanggan)) = lower(trim(coalesce(p_idpel, '')))
      and nullif(btrim(coalesce(p_biller, '')), '') is not null
      and lower(trim(c.biller_id)) = lower(trim(p_biller))
      and not public.is_shared_supervisor_rbm(c.rbm_code)
  )
$$;

create or replace function private.p124_biller_in_ulp(p_username text, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.billers b
    where lower(trim(coalesce(b.username, ''))) = lower(trim(coalesce(p_username, '')))
      and nullif(btrim(coalesce(p_username, '')), '') is not null
      and p_ulp is not null
      and b.ulp_id::text = p_ulp
  )
$$;

create or replace function private.p124_biller_row_in_ulp(p_biller_ref text, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.billers b
    where (lower(trim(coalesce(b.username, ''))) = lower(trim(coalesce(p_biller_ref, '')))
           or b.id::text = coalesce(p_biller_ref, ''))
      and nullif(btrim(coalesce(p_biller_ref, '')), '') is not null
      and p_ulp is not null
      and b.ulp_id::text = p_ulp
  )
$$;

create or replace function private.p124_biller_row_is_own(p_biller_ref text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.billers b
    where nullif(btrim(coalesce(private.current_user_biller_id(), '')), '') is not null
      and (lower(trim(coalesce(b.username, ''))) = lower(trim(coalesce(p_biller_ref, '')))
           or b.id::text = coalesce(p_biller_ref, ''))
      and lower(trim(coalesce(b.username, ''))) = lower(trim(private.current_user_biller_id()))
  )
$$;

create or replace function private.p124_profile_in_ulp(p_profile_id uuid, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.profiles t
    where t.id = p_profile_id
      and t.active = true
      and p_ulp is not null
      and t.ulp_id::text = p_ulp
  )
$$;

create or replace function private.p124_task_in_ulp(p_task_id uuid, p_ulp text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.field_tasks t
    join public.customers c on c.id_pelanggan = t.id_pelanggan
    where t.id = p_task_id
      and p_ulp is not null
      and coalesce(c.ulp_id, public.ulp_legacy_id()) = p_ulp
  )
$$;

create or replace function private.p124_task_in_biller_scope(p_task_id uuid, p_user uuid, p_biller text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.field_tasks t
    join public.customers c on c.id_pelanggan = t.id_pelanggan
    where t.id = p_task_id
      and t.assigned_to = p_user
      and nullif(btrim(coalesce(p_biller, '')), '') is not null
      and not public.is_shared_supervisor_rbm(c.rbm_code)
  )
$$;

create or replace function private.p124_profile_handle_in_scope(p_user_id uuid)
returns boolean language sql stable security definer set search_path to 'public', 'pg_temp' as $$
  select public.is_global_admin()
    or (
      public.ppob_is_admin()
      and public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
      and public.current_profile_ulp_id() is not null
      and exists (
        select 1 from public.profiles t
        where t.id = p_user_id
          and t.ulp_id::text = public.current_profile_ulp_id()
      )
    )
$$;

create or replace function private.p124_idpel_not_shared(p_idpel text)
returns boolean language sql stable security definer set search_path to '' as $$
  select not exists (
    select 1 from public.customers c
    where lower(trim(coalesce(c.id_pelanggan, ''))) = lower(trim(coalesce(p_idpel, '')))
      and public.is_shared_supervisor_rbm(c.rbm_code)
  )
$$;

create or replace function private.p124_idpel_in_biller_scope(p_idpel text, p_profile_ulp text, p_biller text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where lower(trim(coalesce(c.id_pelanggan, ''))) = lower(trim(coalesce(p_idpel, '')))
      and nullif(btrim(coalesce(p_biller, '')), '') is not null
      and not public.is_shared_supervisor_rbm(c.rbm_code)
      and (
        lower(trim(coalesce(c.biller_id, ''))) = lower(trim(p_biller))
        or (p_profile_ulp is not null
            and coalesce(c.ulp_id, public.ulp_legacy_id()) = p_profile_ulp)
      )
  )
$$;

create or replace function private.p124_customer_in_biller_scope(p_customer_id uuid, p_profile_ulp text, p_biller text)
returns boolean language sql stable security definer set search_path to '' as $$
  select exists (
    select 1 from public.customers c
    where c.id = p_customer_id
      and nullif(btrim(coalesce(p_biller, '')), '') is not null
      and not public.is_shared_supervisor_rbm(c.rbm_code)
      and (
        lower(trim(coalesce(c.biller_id, ''))) = lower(trim(p_biller))
        or (p_profile_ulp is not null
            and coalesce(c.ulp_id, public.ulp_legacy_id()) = p_profile_ulp)
      )
  )
$$;

revoke all on function private.p124_customer_in_ulp(uuid, text) from public, anon;
revoke all on function private.p124_customer_in_ulp_by_idpel(text, text) from public, anon;
revoke all on function private.p124_customer_owned_by_biller(uuid, text) from public, anon;
revoke all on function private.p124_customer_owned_by_biller_idpel(text, text) from public, anon;
revoke all on function private.p124_biller_in_ulp(text, text) from public, anon;
revoke all on function private.p124_biller_row_in_ulp(text, text) from public, anon;
revoke all on function private.p124_profile_in_ulp(uuid, text) from public, anon;
revoke all on function private.p124_task_in_ulp(uuid, text) from public, anon;
revoke all on function private.p124_task_in_biller_scope(uuid, uuid, text) from public, anon;
revoke all on function private.p124_biller_row_is_own(text) from public, anon;
revoke all on function private.p124_idpel_not_shared(text) from public, anon;
revoke all on function private.p124_idpel_in_biller_scope(text, text, text) from public, anon;
revoke all on function private.p124_customer_in_biller_scope(uuid, text, text) from public, anon;
revoke all on function private.p124_profile_handle_in_scope(uuid) from public, anon;
grant execute on function private.p124_biller_row_is_own(text) to authenticated;
grant execute on function private.p124_idpel_not_shared(text) to authenticated;
grant execute on function private.p124_idpel_in_biller_scope(text, text, text) to authenticated;
grant execute on function private.p124_customer_in_biller_scope(uuid, text, text) to authenticated;
grant execute on function private.p124_customer_in_ulp(uuid, text) to authenticated;
grant execute on function private.p124_customer_in_ulp_by_idpel(text, text) to authenticated;
grant execute on function private.p124_customer_owned_by_biller(uuid, text) to authenticated;
grant execute on function private.p124_customer_owned_by_biller_idpel(text, text) to authenticated;
grant execute on function private.p124_biller_in_ulp(text, text) to authenticated;
grant execute on function private.p124_biller_row_in_ulp(text, text) to authenticated;
grant execute on function private.p124_profile_in_ulp(uuid, text) to authenticated;
grant execute on function private.p124_task_in_ulp(uuid, text) to authenticated;
grant execute on function private.p124_task_in_biller_scope(uuid, uuid, text) to authenticated;
grant execute on function private.p124_profile_handle_in_scope(uuid) to authenticated;

-- ---------------------------------------------------------------------------
-- 1. Lock 36 RLS-OFF backup/log tables + 25 RLS-ON no-policy tables
-- ---------------------------------------------------------------------------
alter table public._bak_phase81_billers enable row level security;
alter table public._bak_phase81_profiles enable row level security;
alter table public._bak_phase82_customers_tsa enable row level security;
alter table public._bak_phase82x1_willy_rename enable row level security;
alter table public._bak_phase83_consolidated_idpels enable row level security;
alter table public.billing_carry_amount_align_log enable row level security;
alter table public.billing_carry_amount_backup_20261121 enable row level security;
alter table public.billing_carry_paid_close_20261122 enable row level security;
alter table public.billing_carry_paid_evidence_20261122 enable row level security;
alter table public.billing_consolidated_overlap_backup_20261121 enable row level security;
alter table public.billing_duefix_backup_20261121 enable row level security;
alter table public.billing_irisan_carry_backup_20261115 enable row level security;
alter table public.billing_irisan_murni_align_backup_20261121 enable row level security;
alter table public.billing_irisan_murni_align_log enable row level security;
alter table public.billing_irisan_review_20261115 enable row level security;
alter table public.billing_korektif_fix_backup_20261121 enable row level security;
alter table public.billing_paid_notification_cleanup_20261121 enable row level security;
alter table public.billing_paid_notification_restore_20261121 enable row level security;
alter table public.billing_paid_reconcile_backup_20261121 enable row level security;
alter table public.billing_penalty_split_backup_20261121 enable row level security;
alter table public.billing_prepaid_dead_rows_backup_20261122 enable row level security;
alter table public.billing_provider_paid_carry_close_log enable row level security;
alter table public.billing_provider_paid_reconciliation_20261121 enable row level security;
alter table public.billings_index_backup_20261122 enable row level security;
alter table public.cron_job_backup_20261122 enable row level security;
alter table public.cron_job_backup_inquiryopt_20261201 enable row level security;
alter table public.function_backup_20261122 enable row level security;
alter table public.pitu_prepaid_blocklist enable row level security;
alter table public.pitu_requeue_backup_20261121 enable row level security;
alter table public.pitu_retry_dead_backup_20261130 enable row level security;
alter table public.pitu_sync_retry_queue_bak_20261112_pending_202610 enable row level security;
alter table public.pitu_sync_retry_queue_revive_bak_20261113 enable row level security;
alter table public.pitu_sync_retry_queue_revive_bak_20261114 enable row level security;
alter table public.profiles_backup_20261121 enable row level security;
alter table public.search_global_customers_backup_20261122 enable row level security;
alter table public.system_configuration_backup_20261122 enable row level security;

revoke all privileges on table
  public._bak_phase81_billers,
  public._bak_phase81_profiles,
  public._bak_phase82_customers_tsa,
  public._bak_phase82x1_willy_rename,
  public._bak_phase83_consolidated_idpels,
  public.billing_carry_amount_align_log,
  public.billing_carry_amount_backup_20261121,
  public.billing_carry_paid_close_20261122,
  public.billing_carry_paid_evidence_20261122,
  public.billing_consolidated_overlap_backup_20261121,
  public.billing_duefix_backup_20261121,
  public.billing_irisan_carry_backup_20261115,
  public.billing_irisan_murni_align_backup_20261121,
  public.billing_irisan_murni_align_log,
  public.billing_irisan_review_20261115,
  public.billing_korektif_fix_backup_20261121,
  public.billing_paid_notification_cleanup_20261121,
  public.billing_paid_notification_restore_20261121,
  public.billing_paid_reconcile_backup_20261121,
  public.billing_penalty_split_backup_20261121,
  public.billing_prepaid_dead_rows_backup_20261122,
  public.billing_provider_paid_carry_close_log,
  public.billing_provider_paid_reconciliation_20261121,
  public.billings_index_backup_20261122,
  public.cron_job_backup_20261122,
  public.cron_job_backup_inquiryopt_20261201,
  public.function_backup_20261122,
  public.pitu_prepaid_blocklist,
  public.pitu_requeue_backup_20261121,
  public.pitu_retry_dead_backup_20261130,
  public.pitu_sync_retry_queue_bak_20261112_pending_202610,
  public.pitu_sync_retry_queue_revive_bak_20261113,
  public.pitu_sync_retry_queue_revive_bak_20261114,
  public.profiles_backup_20261121,
  public.search_global_customers_backup_20261122,
  public.system_configuration_backup_20261122
from public, anon, authenticated;

revoke all privileges on table
  public.admin_monitoring_settings,
  public.admin_ops_requests,
  public.billing_data_quarantine,
  public.billing_master_staging,
  public.billing_reconciliation_log,
  public.broadcast_priority_billers,
  public.broadcasts,
  public.customer_import_staging_v2_backup_20261122_stageb,
  public.customer_import_staging_v2_stagec_backup_20261122,
  public.customers_backup_20261122_meterfix,
  public.customers_backup_20261122_stageab,
  public.customers_backup_20261122_stagec,
  public.invoice_print_logs,
  public.meter_fix_duplicates_20261122,
  public.meter_fix_map_20261122,
  public.pitu_category_audit_queue,
  public.pitu_category_audit_results,
  public.pitu_paid_nominal_recovery_queue,
  public.pitu_stand_meter_queue,
  public.pitu_sync_retry_queue,
  public.ppob_iak_balance_state,
  public.ppob_topup_invoices,
  public.stage_c_hold_20261122,
  public.stage_c_map_20261122,
  public.system_health_snapshots
from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- 2. audit_logs
-- ---------------------------------------------------------------------------
drop policy if exists audit_insert_authenticated on public.audit_logs;
drop policy if exists audit_select_manager on public.audit_logs;

create policy audit_logs_select_p124 on public.audit_logs
for select to authenticated
using (
  user_id = (select auth.uid())
  or public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and (
      ulp_id::text = public.current_profile_ulp_id()
      or (ulp_id is null and user_id is not null
          and private.p124_profile_in_ulp(user_id, public.current_profile_ulp_id()))
    )
  )
);

create policy audit_logs_insert_p124 on public.audit_logs
for insert to authenticated
with check (
  user_id = (select auth.uid())
  and (
    public.is_global_admin()
    or ulp_id is null
    or ulp_id::text = public.current_profile_ulp_id()
  )
);

-- ---------------------------------------------------------------------------
-- 3. biller_live_locations (read policy only; self upsert/update stay)
-- ---------------------------------------------------------------------------
drop policy if exists bl_locations_read_scope on public.biller_live_locations;

create policy bl_locations_read_p124 on public.biller_live_locations
for select to authenticated
using (
  profile_id = (select auth.uid())
  or public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_profile_in_ulp(profile_id, public.current_profile_ulp_id())
  )
);

-- ---------------------------------------------------------------------------
-- 4. biller_master
-- ---------------------------------------------------------------------------
drop policy if exists biller_master_manager_delete on public.biller_master;
drop policy if exists biller_master_manager_insert on public.biller_master;
drop policy if exists biller_master_manager_update on public.biller_master;
drop policy if exists biller_master_select_scoped on public.biller_master;

create policy biller_master_select_p124 on public.biller_master
for select to authenticated
using (
  public.is_global_admin()
  or (
    private.current_user_biller_id() is not null
    and lower(trim(coalesce(username, ''))) = lower(trim(private.current_user_biller_id()))
  )
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
);

create policy biller_master_insert_p124 on public.biller_master
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
);

create policy biller_master_update_p124 on public.biller_master
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
);

create policy biller_master_delete_p124 on public.biller_master
for delete to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
);

-- ---------------------------------------------------------------------------
-- 5. customer_change_history
-- ---------------------------------------------------------------------------
drop policy if exists customer_change_history_select on public.customer_change_history;

create policy customer_change_history_select_p124 on public.customer_change_history
for select to authenticated
using (
  changed_by = (select auth.uid())
  or public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp_by_idpel(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and private.p124_customer_owned_by_biller_idpel(customer_id, private.current_user_biller_id())
  )
);

-- ---------------------------------------------------------------------------
-- 6. customer_import_staging_v2
-- ---------------------------------------------------------------------------
drop policy if exists customer_import_staging_authenticated_select on public.customer_import_staging_v2;

create policy customer_import_staging_select_p124 on public.customer_import_staging_v2
for select to authenticated
using (
  public.is_global_admin()
  or (
    private.current_user_biller_id() is not null
    and lower(trim(coalesce(username, ''))) = lower(trim(private.current_user_biller_id()))
  )
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_biller_in_ulp(username, public.current_profile_ulp_id())
  )
);

-- ---------------------------------------------------------------------------
-- 7. customer_steps
-- ---------------------------------------------------------------------------
drop policy if exists customer_steps_delete_owner on public.customer_steps;
drop policy if exists customer_steps_insert_owner on public.customer_steps;
drop policy if exists customer_steps_select_authenticated on public.customer_steps;
drop policy if exists customer_steps_update_owner on public.customer_steps;

create policy customer_steps_select_p124 on public.customer_steps
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

create policy customer_steps_insert_p124 on public.customer_steps
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

create policy customer_steps_update_p124 on public.customer_steps
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

create policy customer_steps_delete_p124 on public.customer_steps
for delete to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

-- ---------------------------------------------------------------------------
-- 8. field_task_events / field_tasks / field_visits
-- ---------------------------------------------------------------------------
drop policy if exists field_task_events_insert on public.field_task_events;
drop policy if exists field_task_events_select on public.field_task_events;

create policy field_task_events_select_p124 on public.field_task_events
for select to authenticated
using (
  actor_id = (select auth.uid())
  or public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_task_in_ulp(task_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and private.p124_task_in_biller_scope(task_id, (select auth.uid()), private.current_user_biller_id())
  )
);

create policy field_task_events_insert_p124 on public.field_task_events
for insert to authenticated
with check (
  actor_id = (select auth.uid())
  and (
    public.is_global_admin()
    or (
      public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
      and private.p124_task_in_ulp(task_id, public.current_profile_ulp_id())
    )
    or (
      private.current_user_biller_id() is not null
      and private.p124_task_in_biller_scope(task_id, (select auth.uid()), private.current_user_biller_id())
    )
  )
);

drop policy if exists field_tasks_select_scoped on public.field_tasks;
drop policy if exists field_tasks_update_scoped on public.field_tasks;

create policy field_tasks_select_p124 on public.field_tasks
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and assigned_to = (select auth.uid())
    and private.p124_idpel_in_biller_scope(id_pelanggan, public.current_profile_ulp_id(), private.current_user_biller_id())
  )
);

create policy field_tasks_update_p124 on public.field_tasks
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and assigned_to = (select auth.uid())
    and private.p124_idpel_in_biller_scope(id_pelanggan, public.current_profile_ulp_id(), private.current_user_biller_id())
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and assigned_to = (select auth.uid())
    and private.p124_idpel_in_biller_scope(id_pelanggan, public.current_profile_ulp_id(), private.current_user_biller_id())
  )
);

drop policy if exists field_visits_insert on public.field_visits;
drop policy if exists field_visits_select on public.field_visits;

create policy field_visits_select_p124 on public.field_visits
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_in_biller_scope(customer_id, public.current_profile_ulp_id(), private.current_user_biller_id())
  )
);

create policy field_visits_insert_p124 on public.field_visits
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_customer_in_ulp(customer_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_in_biller_scope(customer_id, public.current_profile_ulp_id(), private.current_user_biller_id())
  )
);

-- ---------------------------------------------------------------------------
-- 9. invoices / payments
-- ---------------------------------------------------------------------------
drop policy if exists invoices_insert_manager on public.invoices;
drop policy if exists invoices_select_scoped on public.invoices;
drop policy if exists invoices_update_manager on public.invoices;

create policy invoices_select_p124 on public.invoices
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    and public.current_profile_ulp_id() is not null
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

create policy invoices_insert_p124 on public.invoices
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    and public.current_profile_ulp_id() is not null
  )
);

create policy invoices_update_p124 on public.invoices
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    and public.current_profile_ulp_id() is not null
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    and public.current_profile_ulp_id() is not null
  )
);

drop policy if exists payments_select_scoped on public.payments;

create policy payments_select_p124 on public.payments
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
    and public.current_profile_ulp_id() is not null
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and private.p124_customer_owned_by_biller(customer_id, private.current_user_biller_id())
  )
);

-- ---------------------------------------------------------------------------
-- 10. master_biller / rbm / rbm_routes / pdil_*
-- ---------------------------------------------------------------------------
drop policy if exists master_biller_delete_manager on public.master_biller;
drop policy if exists master_biller_insert_manager on public.master_biller;
drop policy if exists master_biller_select_scoped on public.master_biller;
drop policy if exists master_biller_update_manager on public.master_biller;

create policy master_biller_select_p124 on public.master_biller
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(coalesce(username, ''))) = lower(trim(private.current_user_biller_id()))
    and not public.is_shared_supervisor_rbm(kode_rbm)
  )
);

create policy master_biller_insert_p124 on public.master_biller
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
);

create policy master_biller_update_p124 on public.master_biller
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
);

create policy master_biller_delete_p124 on public.master_biller
for delete to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
);

drop policy if exists "Biller Only Sees Own RBM" on public.rbm;

create policy rbm_select_p124 on public.rbm
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and not public.is_shared_supervisor_rbm(code)
  )
);

drop policy if exists rbm_insert_manager on public.rbm_routes;
drop policy if exists rbm_select_scoped on public.rbm_routes;
drop policy if exists rbm_update_manager on public.rbm_routes;

create policy rbm_routes_select_p124 on public.rbm_routes
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and (
      (ulp_id is not null and ulp_id::text = public.current_profile_ulp_id())
      or private.p124_biller_row_in_ulp(biller_id, public.current_profile_ulp_id())
    )
  )
  or (
    private.current_user_biller_id() is not null
    and not public.is_shared_supervisor_rbm(code)
    and private.p124_biller_row_is_own(biller_id)
  )
);

create policy rbm_routes_insert_p124 on public.rbm_routes
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and (
      (ulp_id is not null and ulp_id::text = public.current_profile_ulp_id())
      or private.p124_biller_row_in_ulp(biller_id, public.current_profile_ulp_id())
    )
  )
);

create policy rbm_routes_update_p124 on public.rbm_routes
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and (
      (ulp_id is not null and ulp_id::text = public.current_profile_ulp_id())
      or private.p124_biller_row_in_ulp(biller_id, public.current_profile_ulp_id())
    )
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and (
      (ulp_id is not null and ulp_id::text = public.current_profile_ulp_id())
      or private.p124_biller_row_in_ulp(biller_id, public.current_profile_ulp_id())
    )
  )
);

drop policy if exists pdil_customer_master_select on public.pdil_customer_master;

create policy pdil_customer_master_select_p124 on public.pdil_customer_master
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(coalesce(biller_id, ''))) = lower(trim(private.current_user_biller_id()))
    and not public.is_shared_supervisor_rbm(rbm)
  )
);

drop policy if exists pdil_records_insert_self on public.pdil_records;
drop policy if exists pdil_records_select_scoped on public.pdil_records;
drop policy if exists pdil_records_update_scoped on public.pdil_records;

create policy pdil_records_select_p124 on public.pdil_records
for select to authenticated
using (
  public.is_global_admin()
  or submitted_by = (select auth.uid())
  or verified_by = (select auth.uid())
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and private.p124_customer_owned_by_biller_idpel(id_pelanggan, private.current_user_biller_id())
  )
);

create policy pdil_records_insert_p124 on public.pdil_records
for insert to authenticated
with check (
  public.current_profile_role() in ('ADMIN', 'SUPERVISOR', 'BILLER')
  and (submitted_by = (select auth.uid()) or verified_by = (select auth.uid()))
  and (
    public.is_global_admin()
    or (
      public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
      and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
    )
    or (
      public.current_profile_role() = 'BILLER'
      and private.current_user_biller_id() is not null
      and private.p124_customer_owned_by_biller_idpel(id_pelanggan, private.current_user_biller_id())
    )
  )
);

create policy pdil_records_update_p124 on public.pdil_records
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and private.p124_customer_owned_by_biller_idpel(id_pelanggan, private.current_user_biller_id())
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_customer_in_ulp_by_idpel(id_pelanggan, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and private.p124_customer_owned_by_biller_idpel(id_pelanggan, private.current_user_biller_id())
  )
);

drop policy if exists pdil_insert_scoped on public.pdil_requests;
drop policy if exists pdil_select_scoped on public.pdil_requests;
drop policy if exists pdil_update_manager on public.pdil_requests;

create policy pdil_requests_select_p124 on public.pdil_requests
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
  )
);

create policy pdil_requests_insert_p124 on public.pdil_requests
for insert to authenticated
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    public.current_profile_role() = 'SUPERVISOR'
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
    and created_by = (select auth.uid())::text
  )
);

create policy pdil_requests_update_p124 on public.pdil_requests
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and coalesce(ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
  )
);

-- ---------------------------------------------------------------------------
-- 11. pitu_inquiry_audit
-- ---------------------------------------------------------------------------
drop policy if exists pitu_inquiry_audit_select_scoped on public.pitu_inquiry_audit;

create policy pitu_inquiry_audit_select_p124 on public.pitu_inquiry_audit
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and private.p124_biller_in_ulp(biller_id, public.current_profile_ulp_id())
  )
  or (
    private.current_user_biller_id() is not null
    and lower(trim(biller_id)) = lower(trim(private.current_user_biller_id()))
  )
);

-- ---------------------------------------------------------------------------
-- 12. profiles
-- ---------------------------------------------------------------------------
drop policy if exists profiles_select_self_or_manager on public.profiles;
drop policy if exists profiles_admin_update on public.profiles;

create policy profiles_select_self_or_manager_p124 on public.profiles
for select to authenticated
using (
  id = (select auth.uid())
  or public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and nullif(btrim(coalesce(ulp_id::text, '')), '') is not null
    and ulp_id::text = public.current_profile_ulp_id()
  )
);

create policy profiles_admin_update_p124 on public.profiles
for update to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and nullif(btrim(coalesce(ulp_id::text, '')), '') is not null
    and ulp_id::text = public.current_profile_ulp_id()
  )
)
with check (
  public.is_global_admin()
  or (
    public.current_profile_role() = 'ADMIN'
    and public.current_profile_ulp_id() is not null
    and nullif(btrim(coalesce(ulp_id::text, '')), '') is not null
    and ulp_id::text = public.current_profile_ulp_id()
  )
);

-- ---------------------------------------------------------------------------
-- 13. PPOB tables (per-ULP PPOB admin scope; global IAK/audit = global admin)
-- ---------------------------------------------------------------------------
drop policy if exists ppob_members_select on public.ppob_members;
create policy ppob_members_select_p124 on public.ppob_members
for select to authenticated
using (user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(user_id));

drop policy if exists ppob_wallets_select on public.ppob_wallets;
create policy ppob_wallets_select_p124 on public.ppob_wallets
for select to authenticated
using (user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(user_id));

drop policy if exists ppob_topups_select on public.ppob_topups;
create policy ppob_topups_select_p124 on public.ppob_topups
for select to authenticated
using (user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(user_id));

drop policy if exists ppob_transactions_select on public.ppob_transactions;
create policy ppob_transactions_select_p124 on public.ppob_transactions
for select to authenticated
using (user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(user_id));

drop policy if exists ppob_wallet_ledger_select on public.ppob_wallet_ledger;
create policy ppob_wallet_ledger_select_p124 on public.ppob_wallet_ledger
for select to authenticated
using (user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(user_id));

drop policy if exists ppob_transaction_events_select on public.ppob_transaction_events;
create policy ppob_transaction_events_select_p124 on public.ppob_transaction_events
for select to authenticated
using (
  exists (
    select 1 from public.ppob_transactions t
    where t.id = ppob_transaction_events.transaction_id
      and (t.user_id = (select auth.uid()) or private.p124_profile_handle_in_scope(t.user_id))
  )
);

drop policy if exists ppob_audit_select on public.ppob_audit;
create policy ppob_audit_select_p124 on public.ppob_audit
for select to authenticated
using (public.ppob_is_admin() and public.is_global_admin());

drop policy if exists ppob_iak_deposits_select on public.ppob_iak_deposits;
create policy ppob_iak_deposits_select_p124 on public.ppob_iak_deposits
for select to authenticated
using (public.ppob_is_admin() and public.is_global_admin());

-- ---------------------------------------------------------------------------
-- 14. sync_jobs / sync_error_logs / system_configuration / billing import
-- ---------------------------------------------------------------------------
drop policy if exists "Admin can view sync error logs" on public.sync_error_logs;
create policy sync_error_logs_select_p124 on public.sync_error_logs
for select to authenticated
using (public.is_global_admin());

drop policy if exists "Admin can manage sync jobs" on public.sync_jobs;
create policy sync_jobs_all_p124 on public.sync_jobs
for all to authenticated
using (public.is_global_admin())
with check (public.is_global_admin());

drop policy if exists "Anyone can read active system configuration" on public.system_configuration;
drop policy if exists system_configuration_admin_delete on public.system_configuration;
drop policy if exists system_configuration_admin_insert on public.system_configuration;
drop policy if exists system_configuration_admin_update on public.system_configuration;

create policy system_configuration_select_p124 on public.system_configuration
for select to authenticated
using (is_active = true or public.is_global_admin());

create policy system_configuration_insert_p124 on public.system_configuration
for insert to authenticated
with check (public.is_global_admin());

create policy system_configuration_update_p124 on public.system_configuration
for update to authenticated
using (public.is_global_admin())
with check (public.is_global_admin());

create policy system_configuration_delete_p124 on public.system_configuration
for delete to authenticated
using (public.is_global_admin());

drop policy if exists billing_import_batches_insert_manager on public.billing_import_batches;
drop policy if exists billing_import_batches_select_scoped on public.billing_import_batches;
create policy billing_import_batches_insert_p124 on public.billing_import_batches
for insert to authenticated with check (public.is_global_admin());
create policy billing_import_batches_select_p124 on public.billing_import_batches
for select to authenticated using (public.is_global_admin());

drop policy if exists billing_import_rows_select_scoped on public.billing_import_rows;
create policy billing_import_rows_select_p124 on public.billing_import_rows
for select to authenticated using (public.is_global_admin());

drop policy if exists billing_pipeline_runs_insert_manager on public.billing_pipeline_runs;
drop policy if exists billing_pipeline_runs_select_manager on public.billing_pipeline_runs;
create policy billing_pipeline_runs_insert_p124 on public.billing_pipeline_runs
for insert to authenticated with check (public.is_global_admin());
create policy billing_pipeline_runs_select_p124 on public.billing_pipeline_runs
for select to authenticated using (public.is_global_admin());

drop policy if exists billing_scheduler_config_manager on public.billing_scheduler_config;
create policy billing_scheduler_config_all_p124 on public.billing_scheduler_config
for all to authenticated
using (public.is_global_admin())
with check (public.is_global_admin());

drop policy if exists billing_scheduler_runs_manager on public.billing_scheduler_runs;
create policy billing_scheduler_runs_select_p124 on public.billing_scheduler_runs
for select to authenticated using (public.is_global_admin());


-- ---------------------------------------------------------------------------
-- 15. biller_location_history (exact profile ULP; global admin only null)
-- ---------------------------------------------------------------------------
drop policy if exists bl_history_read_scope on public.biller_location_history;
create policy bl_history_read_scope_p124 on public.biller_location_history
for select to authenticated
using (
  public.is_global_admin()
  or (
    public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
    and public.current_profile_ulp_id() is not null
    and private.p124_profile_in_ulp(profile_id, public.current_profile_ulp_id())
  )
);

-- ---------------------------------------------------------------------------
-- 16. Views: remove anon/PUBLIC and write grants; authenticated read stays
--     subject to security_invoker + underlying RLS.
-- ---------------------------------------------------------------------------
revoke all privileges on table
  public.biller_leaderboard,
  public.biller_ranking,
  public.invoice_billing_display
from public, anon, authenticated;
grant select on table
  public.biller_leaderboard,
  public.biller_ranking,
  public.invoice_billing_display
to authenticated;

notify pgrst, 'reload schema';
