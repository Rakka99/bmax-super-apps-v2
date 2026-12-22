-- Applied to Supabase Bmax-Super-Apps on 2026-09-03.
-- Phase 2: RBAC/RLS hardening for operational tables.

drop policy if exists "System can update bills" on public.bills;
drop policy if exists "Users can view bills" on public.bills;
create policy "bills_select_authenticated" on public.bills for select to authenticated using (true);
create policy "bills_insert_manager" on public.bills for insert to authenticated with check (private.is_manager());
create policy "bills_update_manager" on public.bills for update to authenticated using (private.is_manager()) with check (private.is_manager());
create policy "bills_delete_manager" on public.bills for delete to authenticated using (private.is_manager());

drop policy if exists "Admins can insert/update customers" on public.customers;
drop policy if exists "Users can view customers" on public.customers;
drop policy if exists customers_authenticated_select on public.customers;
create policy "customers_select_authenticated" on public.customers for select to authenticated using (true);
create policy "customers_insert_manager" on public.customers for insert to authenticated with check (private.is_manager());
create policy "customers_update_manager" on public.customers for update to authenticated using (private.is_manager()) with check (private.is_manager());
create policy "customers_delete_manager" on public.customers for delete to authenticated using (private.is_manager());

drop policy if exists "Biller Only Sees Own Payments" on public.payments;
drop policy if exists payments_select_scoped on public.payments;
create policy "payments_select_scoped" on public.payments for select to authenticated using (private.is_manager() or lower(trim(coalesce(biller_id,''))) = lower(trim(coalesce(private.current_user_biller_id(),''))));
create policy "payments_insert_manager" on public.payments for insert to authenticated with check (private.is_manager());
create policy "payments_update_manager" on public.payments for update to authenticated using (private.is_manager()) with check (private.is_manager());
create policy "payments_delete_manager" on public.payments for delete to authenticated using (private.is_manager());

drop policy if exists "Users can insert pdil records" on public.pdil_records;
drop policy if exists "Users can view pdil records" on public.pdil_records;
drop policy if exists pdil_records_authenticated_select on public.pdil_records;
create policy "pdil_records_select_scoped" on public.pdil_records for select to authenticated using (private.is_manager() or verified_by = auth.uid());
create policy "pdil_records_insert_self" on public.pdil_records for insert to authenticated with check (verified_by = auth.uid() and current_profile_role() in ('ADMIN','SUPERVISOR','BILLER'));
create policy "pdil_records_update_scoped" on public.pdil_records for update to authenticated using (private.is_manager() or verified_by = auth.uid()) with check (private.is_manager() or verified_by = auth.uid());

drop policy if exists "Users can update their own tasks" on public.field_tasks;
drop policy if exists "Users can view assigned tasks" on public.field_tasks;
create policy "field_tasks_select_scoped" on public.field_tasks for select to authenticated using (current_profile_role() in ('ADMIN','SUPERVISOR') or assigned_to = auth.uid() or assigned_to is null);
create policy "field_tasks_update_scoped" on public.field_tasks for update to authenticated using (current_profile_role() in ('ADMIN','SUPERVISOR') or assigned_to = auth.uid()) with check (current_profile_role() in ('ADMIN','SUPERVISOR') or assigned_to = auth.uid());

alter table public.bills enable row level security;
alter table public.customers enable row level security;
alter table public.payments enable row level security;
alter table public.pdil_records enable row level security;
alter table public.field_tasks enable row level security;
