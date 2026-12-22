-- Guard IDPEL prabayar agar tidak masuk inquiry pascabayar lagi.
--
-- 1) Tabel blocklist permanen (bisa ditambah IDPEL prabayar lain).
-- 2) Trigger BEFORE INSERT pada billings + pitu_sync_retry_queue:
--    baris periode >= 202611 untuk IDPEL blocklist dilewati (RETURN NULL).
-- 3) Tandai terminal di system_configuration milik biller masing-masing:
--    edge `pitu-pln-inquiry` sudah membaca failed_idpels[...].terminal
--    dan tidak akan memilih IDPEL itu pada lane MISSING_BILLING.
--
-- IDPEL:
--   535110062603 -> biller 53511.elirohyana
--   535110183619 -> biller 53511.wildan

\set ON_ERROR_STOP on

begin;

create table if not exists public.pitu_prepaid_blocklist (
    idpel      text primary key,
    reason     text not null default 'PRABAYAR',
    evidence   jsonb not null default '{}'::jsonb,
    active     boolean not null default true,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

revoke all on public.pitu_prepaid_blocklist from anon, authenticated;
grant select on public.pitu_prepaid_blocklist to service_role;

insert into public.pitu_prepaid_blocklist (idpel, reason, evidence, active, updated_at)
values
    ('535110062603', 'PRABAYAR', jsonb_build_object(
        'source', 'USER_CONFIRMATION',
        'confirmed_at', '2026-11-22',
        'dead_period', '202611',
        'dead_amount', 386942,
        'dead_penalty', 3000,
        'provider_error', 'Please report this endpoint to support@pitucode.com',
        'note', 'Baris 202611 dihapus; histori 202608-202610 dipertahankan.'
    ), true, now()),
    ('535110183619', 'PRABAYAR', jsonb_build_object(
        'source', 'USER_CONFIRMATION',
        'confirmed_at', '2026-11-22',
        'dead_period', '202611',
        'dead_amount', 279458,
        'dead_penalty', 3000,
        'provider_error', 'Please report this endpoint to support@pitucode.com',
        'note', 'Baris 202611 dihapus; histori 202608-202610 dipertahankan.'
    ), true, now())
on conflict (idpel) do update
set reason = excluded.reason,
    evidence = excluded.evidence,
    active = true,
    updated_at = now();

create or replace function public.skip_prepaid_postpaid_rows()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
    v_idpel text;
begin
    -- Jangan ganggu re-import histori sebelum 202611.
    if new.period < '202611' then
        return new;
    end if;

    if tg_table_name = 'billings' then
        select c.id_pelanggan into v_idpel
        from public.customers c
        where c.id = new.customer_id;
    elsif tg_table_name = 'pitu_sync_retry_queue' then
        v_idpel := new.idpel;
    end if;

    if v_idpel is not null and exists (
        select 1
        from public.pitu_prepaid_blocklist b
        where b.idpel = v_idpel and b.active
    ) then
        return null; -- skip insert tanpa menggagalkan batch
    end if;

    return new;
end;
$function$;

drop trigger if exists billings_skip_prepaid on public.billings;
create trigger billings_skip_prepaid
before insert on public.billings
for each row execute function public.skip_prepaid_postpaid_rows();

drop trigger if exists pitu_retry_skip_prepaid on public.pitu_sync_retry_queue;
create trigger pitu_retry_skip_prepaid
before insert on public.pitu_sync_retry_queue
for each row execute function public.skip_prepaid_postpaid_rows();

-- Backup dua config yang akan diubah.
create table if not exists public.system_configuration_backup_20261122 as
select now() as captured_at, sc.*
from public.system_configuration sc
where sc.config_key in (
    'pitu_missing_retry_53511_elirohyana',
    'pitu_missing_retry_53511_wildan'
);

update public.system_configuration
set config_value = jsonb_set(
        config_value,
        '{failed_idpels,535110062603}',
        jsonb_build_object(
            'period', '202611',
            'terminal', true,
            'last_error', 'PREPAID_IDPEL',
            'updated_at', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
            'terminal_at', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
            'attempt_count', 5,
            'next_retry_at', null
        ),
        true
    ),
    updated_at = now()
where config_key = 'pitu_missing_retry_53511_elirohyana';

update public.system_configuration
set config_value = jsonb_set(
        config_value,
        '{failed_idpels,535110183619}',
        jsonb_build_object(
            'period', '202611',
            'terminal', true,
            'last_error', 'PREPAID_IDPEL',
            'updated_at', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
            'terminal_at', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
            'attempt_count', 5,
            'next_retry_at', null
        ),
        true
    ),
    updated_at = now()
where config_key = 'pitu_missing_retry_53511_wildan';

commit;

-- Verifikasi.
select idpel, reason, active, evidence->>'dead_period' dead_period
from public.pitu_prepaid_blocklist order by idpel;

select config_key,
       config_value->'failed_idpels'->'535110062603' as idpel_a,
       config_value->'failed_idpels'->'535110183619' as idpel_b
from public.system_configuration
where config_key in ('pitu_missing_retry_53511_elirohyana','pitu_missing_retry_53511_wildan')
order by config_key;

select tgname, tgrelid::regclass as table_name
from pg_trigger
where not tgisinternal
  and tgname in ('billings_skip_prepaid','pitu_retry_skip_prepaid')
order by 1;
