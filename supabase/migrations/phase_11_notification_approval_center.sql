-- Phase 11: Notification & Approval Center
-- Applied to Supabase project pcvzfthpbytrydsvrhtg

alter table public.pdil_records add column if not exists submitted_by uuid;

create table if not exists public.user_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  type text not null,
  title text not null,
  message text not null,
  entity_type text,
  entity_id uuid,
  read_at timestamptz,
  created_at timestamptz not null default now()
);

alter table public.user_notifications enable row level security;

create policy user_notifications_select_own on public.user_notifications
for select to authenticated using (user_id = auth.uid());

create policy user_notifications_update_own on public.user_notifications
for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Client write is intentionally denied; notifications are generated server-side.
revoke all on public.user_notifications from anon, public;
grant select, update on public.user_notifications to authenticated;

-- Realtime is enabled for per-user refresh.
alter publication supabase_realtime add table public.user_notifications;

-- See live Supabase migration for trigger/RPC definitions.
