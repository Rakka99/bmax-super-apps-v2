-- Phase 129: Global cross-lane pacer for DigiPro SB inquiry quota.
--
-- Dipisahkan dari `pitu_provider_pacer` (phase 128) supaya kedua provider punya
-- antrean slot sendiri: rollback via env `PLN_INQUIRY_PROVIDER=PITUCODE` tidak
-- mencampur jadwal/kuota PituCode dengan DigiPro. Struktur dan semantik RPC sama:
-- `claim_digipro_provider_slot` mengembalikan berapa ms pemanggil harus menunggu
-- sebelum mengirim request; `defer_digipro_provider_slot` memajukan slot berikutnya
-- (dipakai setelah HTTP 429 / backoff terukur).
--
-- Additive: tidak mengubah tabel/RPC PituCode yang sudah berjalan.

begin;

create table if not exists public.digipro_provider_pacer (
  id text primary key,
  next_allowed_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.digipro_provider_pacer enable row level security;
revoke all on table public.digipro_provider_pacer from public, anon, authenticated;
grant select, insert, update, delete on table public.digipro_provider_pacer to service_role;

insert into public.digipro_provider_pacer(id, next_allowed_at, updated_at)
values ('digipro_shared_key', now(), now())
on conflict (id) do nothing;

create or replace function public.claim_digipro_provider_slot(p_gap_ms integer default 1000)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_gap integer := greatest(500, least(60000, coalesce(p_gap_ms, 1000)));
  v_now timestamptz := clock_timestamp();
  v_slot timestamptz;
  v_delay_ms integer;
begin
  insert into public.digipro_provider_pacer(id, next_allowed_at, updated_at)
  values ('digipro_shared_key', v_now, v_now)
  on conflict (id) do nothing;

  select next_allowed_at into v_slot
  from public.digipro_provider_pacer
  where id = 'digipro_shared_key'
  for update;

  if v_slot is null or v_slot < v_now then
    v_slot := v_now;
  end if;

  update public.digipro_provider_pacer
  set next_allowed_at = v_slot + make_interval(secs => v_gap / 1000.0),
      updated_at = v_now
  where id = 'digipro_shared_key';

  v_delay_ms := greatest(0, least(120000, ceil(extract(epoch from (v_slot - v_now)) * 1000)::integer));
  return v_delay_ms;
end;
$$;

create or replace function public.defer_digipro_provider_slot(p_delay_ms integer)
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
  insert into public.digipro_provider_pacer(id, next_allowed_at, updated_at)
  values ('digipro_shared_key', v_until, v_now)
  on conflict (id) do update
    set next_allowed_at = greatest(digipro_provider_pacer.next_allowed_at, excluded.next_allowed_at),
        updated_at = excluded.updated_at;

  select next_allowed_at into v_next
  from public.digipro_provider_pacer
  where id = 'digipro_shared_key';
  return greatest(0, ceil(extract(epoch from (v_next - clock_timestamp())) * 1000)::integer);
end;
$$;

revoke all on function public.claim_digipro_provider_slot(integer) from public, anon, authenticated;
revoke all on function public.defer_digipro_provider_slot(integer) from public, anon, authenticated;
grant execute on function public.claim_digipro_provider_slot(integer) to service_role;
grant execute on function public.defer_digipro_provider_slot(integer) to service_role;

commit;
