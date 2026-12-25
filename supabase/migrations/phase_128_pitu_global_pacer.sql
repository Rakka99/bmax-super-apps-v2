-- Phase 128: Global cross-lane pacer for PituCode single-key inquiry quota.
--
-- PituCode enforces ~5 requests / 10 seconds per API key. Both priority lane
-- crons (21 & 22) now share the same key (BmaxSmdk100616), and the edge runtime
-- can handle both lane invocations concurrently. A single PostgreSQL row
-- reserves each request slot atomically across isolates/lanes so request starts
-- stay >= p_gap_ms apart (default 2800 ms = max ~3.6 requests / 10 s).
--
-- `claim_pitu_provider_slot` returns how many milliseconds the caller must wait
-- before sending the request. `defer_pitu_provider_slot` pushes the next allowed
-- slot forward (used after HTTP 429 "Spam Detected; wait 10 seconds").

begin;

create table if not exists public.pitu_provider_pacer (
  id text primary key,
  next_allowed_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.pitu_provider_pacer enable row level security;
revoke all on table public.pitu_provider_pacer from public, anon, authenticated;
grant select, insert, update, delete on table public.pitu_provider_pacer to service_role;

insert into public.pitu_provider_pacer(id, next_allowed_at, updated_at)
values ('pitu_shared_key', now(), now())
on conflict (id) do nothing;

create or replace function public.claim_pitu_provider_slot(p_gap_ms integer default 2800)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_gap integer := greatest(500, least(60000, coalesce(p_gap_ms, 2800)));
  v_now timestamptz := clock_timestamp();
  v_slot timestamptz;
  v_delay_ms integer;
begin
  insert into public.pitu_provider_pacer(id, next_allowed_at, updated_at)
  values ('pitu_shared_key', v_now, v_now)
  on conflict (id) do nothing;

  select next_allowed_at into v_slot
  from public.pitu_provider_pacer
  where id = 'pitu_shared_key'
  for update;

  if v_slot is null or v_slot < v_now then
    v_slot := v_now;
  end if;

  update public.pitu_provider_pacer
  set next_allowed_at = v_slot + make_interval(secs => v_gap / 1000.0),
      updated_at = v_now
  where id = 'pitu_shared_key';

  v_delay_ms := greatest(0, least(120000, ceil(extract(epoch from (v_slot - v_now)) * 1000)::integer));
  return v_delay_ms;
end;
$$;

create or replace function public.defer_pitu_provider_slot(p_delay_ms integer)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_delay integer := greatest(0, least(120000, coalesce(p_delay_ms, 0)));
  v_now timestamptz := clock_timestamp();
  v_until timestamptz := v_now + make_interval(secs => v_delay / 1000.0);
  v_next timestamptz;
begin
  insert into public.pitu_provider_pacer(id, next_allowed_at, updated_at)
  values ('pitu_shared_key', v_until, v_now)
  on conflict (id) do update
    set next_allowed_at = greatest(pitu_provider_pacer.next_allowed_at, excluded.next_allowed_at),
        updated_at = excluded.updated_at;

  select next_allowed_at into v_next
  from public.pitu_provider_pacer
  where id = 'pitu_shared_key';
  return greatest(0, ceil(extract(epoch from (v_next - clock_timestamp())) * 1000)::integer);
end;
$$;

revoke all on function public.claim_pitu_provider_slot(integer) from public, anon, authenticated;
revoke all on function public.defer_pitu_provider_slot(integer) from public, anon, authenticated;
grant execute on function public.claim_pitu_provider_slot(integer) to service_role;
grant execute on function public.defer_pitu_provider_slot(integer) to service_role;

commit;
