-- BMAX SuperApps Phase 1: server-side role and RLS foundation
-- Run in Supabase SQL Editor. Adjust business-unit columns if your existing schema differs.

create table if not exists public.user_profiles (
  user_id uuid primary key references auth.users(id) on delete cascade,
  role text not null check (role in ('BILLER','SUPERVISOR','ADMIN')),
  full_name text not null default '',
  unit text not null default 'UP3 PLN',
  biller_id text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.user_profiles enable row level security;

create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public
as $$ select exists (select 1 from public.user_profiles p where p.user_id = auth.uid() and p.role = 'ADMIN') $$;

create or replace function public.is_supervisor_or_admin() returns boolean
language sql stable security definer set search_path = public
as $$ select exists (select 1 from public.user_profiles p where p.user_id = auth.uid() and p.role in ('SUPERVISOR','ADMIN')) $$;

create policy user_profiles_self_read on public.user_profiles
for select to authenticated using (user_id = auth.uid() or public.is_supervisor_or_admin());

create policy user_profiles_admin_write on public.user_profiles
for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- IMPORTANT: Do not place role in user_metadata. Role must be controlled server-side.
-- The Android client also reads the verified JWT app_metadata.role; populate it using
-- a trusted Supabase Auth hook/Edge Function, not from the mobile client.
