-- =====================================================================================
-- PHASE 93 — RIWAYAT CETAK INVOICE (BACKOFFICE)
--
-- Aplikasi Biller mencatat setiap invoice yang BERHASIL dicetak ke printer. Data
-- dikirim melalui outbox `sync_queue` (offline-first), lalu RPC `log_invoice_print`
-- menyimpannya di server. Backoffice membaca lewat RPC `admin_invoice_print_logs`.
--
-- Cakupan:
--   * Termasuk invoice mode MONITORING yang belum dibayar (status "BELUM DIBAYAR").
--   * ADMIN global melihat semua; ADMIN per-ULP dan SUPERVISOR dibatasi ULP-nya.
--   * Idempotensi memakai `client_event_id` (UUID dari perangkat), sehingga retry
--     outbox tidak menggandakan baris.
--   * Tidak ada tabel bisnis yang diubah.
--
-- Keamanan:
--   * Hanya role BILLER yang dapat menulis; identitas diambil dari auth.uid(),
--     bukan dari payload klien.
--   * Tabel tidak dapat dibaca/ditulis langsung oleh anon/authenticated; akses
--     hanya melalui RPC security definer yang memvalidasi role + scope.
-- =====================================================================================

begin;

-- ---------------------------------------------------------------------------------
-- 1. TABEL LOG CETAK
-- ---------------------------------------------------------------------------------
create table if not exists public.invoice_print_logs (
    id               uuid primary key default gen_random_uuid(),
    client_event_id  uuid not null unique,
    profile_id       uuid not null references public.profiles(id) on delete cascade,
    biller_id        text,
    username         text,
    full_name        text,
    ulp_id           text,
    transaction_id   text not null,
    customer_id      text not null,
    customer_name    text,
    period           text,
    category         text,
    amount           bigint not null default 0,
    admin_bank       bigint not null default 0,
    penalty          bigint not null default 0,
    total_amount     bigint not null default 0,
    payment_method   text,
    payment_status   text,
    stand_meter      text,
    tarif_daya       text,
    meter_no         text,
    printed_at       timestamptz not null,
    recorded_at      timestamptz not null default now(),
    app_version      text,
    paper_width      integer
);

create index if not exists invoice_print_logs_printed_idx
    on public.invoice_print_logs (printed_at desc);
create index if not exists invoice_print_logs_profile_time_idx
    on public.invoice_print_logs (profile_id, printed_at desc);
create index if not exists invoice_print_logs_biller_time_idx
    on public.invoice_print_logs (biller_id, printed_at desc);
create index if not exists invoice_print_logs_ulp_time_idx
    on public.invoice_print_logs (ulp_id, printed_at desc);
create index if not exists invoice_print_logs_customer_idx
    on public.invoice_print_logs (customer_id);
create index if not exists invoice_print_logs_transaction_idx
    on public.invoice_print_logs (transaction_id);

comment on table public.invoice_print_logs is
    'Riwayat cetak invoice dari aplikasi Biller (termasuk invoice monitoring belum dibayar). Akses hanya via RPC.';

alter table public.invoice_print_logs enable row level security;

-- Tidak ada policy: tabel hanya diakses RPC security definer.
revoke all on public.invoice_print_logs from anon, authenticated;

-- ---------------------------------------------------------------------------------
-- 2. TULIS LOG (DIPANGGIL APLIKASI BILLER)
-- ---------------------------------------------------------------------------------
create or replace function public.log_invoice_print(p_payload jsonb)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid uuid := auth.uid();
    v_profile public.profiles%rowtype;
    v_event uuid;
    v_transaction_id text;
    v_customer_id text;
    v_printed_at timestamptz;
    v_amount bigint;
    v_admin_bank bigint;
    v_penalty bigint;
    v_total bigint;
    v_paper_width integer;
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;
    if p_payload is null or jsonb_typeof(p_payload) <> 'object' then
        raise exception 'Invalid payload';
    end if;

    select * into v_profile from public.profiles where id = v_uid limit 1;
    if v_profile.id is null or v_profile.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_profile.role <> 'BILLER'::public.user_role then
        raise exception 'Only biller can log invoice print';
    end if;

    begin
        v_event := nullif(btrim(coalesce(p_payload->>'client_event_id', '')), '')::uuid;
    exception when others then
        raise exception 'Invalid client_event_id';
    end;

    v_transaction_id := left(btrim(coalesce(p_payload->>'transaction_id', '')), 120);
    v_customer_id := left(btrim(coalesce(p_payload->>'customer_id', '')), 80);
    if v_transaction_id = '' then
        raise exception 'transaction_id required';
    end if;
    if v_customer_id = '' then
        raise exception 'customer_id required';
    end if;

    begin
        v_printed_at := nullif(btrim(coalesce(p_payload->>'printed_at', '')), '')::timestamptz;
    exception when others then
        v_printed_at := null;
    end;
    -- Waktu perangkat tidak boleh melewati waktu server (clock skew / manipulasi).
    v_printed_at := least(coalesce(v_printed_at, now()), now());

    v_amount := case when coalesce(p_payload->>'amount', '') ~ '^[0-9]{1,15}$'
                     then (p_payload->>'amount')::bigint else 0 end;
    v_admin_bank := case when coalesce(p_payload->>'admin_bank', '') ~ '^[0-9]{1,15}$'
                         then (p_payload->>'admin_bank')::bigint else 0 end;
    v_penalty := case when coalesce(p_payload->>'penalty', '') ~ '^[0-9]{1,15}$'
                      then (p_payload->>'penalty')::bigint else 0 end;
    v_total := case when coalesce(p_payload->>'total_amount', '') ~ '^[0-9]{1,15}$'
                    then (p_payload->>'total_amount')::bigint else 0 end;

    v_paper_width := case when coalesce(p_payload->>'paper_width', '') ~ '^[0-9]{1,3}$'
                          then (p_payload->>'paper_width')::integer else null end;
    if v_paper_width is not null and (v_paper_width < 40 or v_paper_width > 120) then
        v_paper_width := null;
    end if;

    insert into public.invoice_print_logs (
        client_event_id, profile_id, biller_id, username, full_name, ulp_id,
        transaction_id, customer_id, customer_name, period, category,
        amount, admin_bank, penalty, total_amount,
        payment_method, payment_status, stand_meter, tarif_daya, meter_no,
        printed_at, app_version, paper_width
    ) values (
        v_event, v_uid, v_profile.biller_id, v_profile.username, v_profile.full_name, v_profile.ulp_id,
        v_transaction_id,
        v_customer_id,
        nullif(left(btrim(coalesce(p_payload->>'customer_name', '')), 200), ''),
        case when coalesce(p_payload->>'period', '') ~ '^[0-9]{6}(,[0-9]{6})*$'
             then p_payload->>'period' else null end,
        nullif(left(btrim(coalesce(p_payload->>'category', '')), 40), ''),
        v_amount, v_admin_bank, v_penalty, v_total,
        nullif(left(btrim(coalesce(p_payload->>'payment_method', '')), 40), ''),
        nullif(left(btrim(coalesce(p_payload->>'payment_status', '')), 40), ''),
        nullif(left(btrim(coalesce(p_payload->>'stand_meter', '')), 120), ''),
        nullif(left(btrim(coalesce(p_payload->>'tarif_daya', '')), 40), ''),
        nullif(left(btrim(coalesce(p_payload->>'meter_no', '')), 80), ''),
        v_printed_at,
        nullif(left(btrim(coalesce(p_payload->>'app_version', '')), 40), ''),
        v_paper_width
    )
    on conflict (client_event_id) do nothing;
end;
$$;

revoke all on function public.log_invoice_print(jsonb) from public, anon;
grant execute on function public.log_invoice_print(jsonb) to authenticated;

-- ---------------------------------------------------------------------------------
-- 3. BACA LOG (BACKOFFICE ADMIN/SUPERVISOR)
-- ---------------------------------------------------------------------------------
create or replace function public.admin_invoice_print_logs(
    p_from timestamptz default null,
    p_to timestamptz default null,
    p_biller text default null,
    p_search text default null,
    p_limit integer default 50,
    p_offset integer default 0
)
returns table (
    id uuid,
    biller_id text,
    username text,
    full_name text,
    ulp_name text,
    transaction_id text,
    customer_id text,
    customer_name text,
    period text,
    category text,
    amount bigint,
    admin_bank bigint,
    penalty bigint,
    total_amount bigint,
    payment_method text,
    payment_status text,
    stand_meter text,
    tarif_daya text,
    meter_no text,
    printed_at timestamptz,
    recorded_at timestamptz,
    app_version text,
    paper_width integer,
    total_count bigint
)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_me public.profiles%rowtype;
    v_from timestamptz := coalesce(p_from, now() - interval '7 days');
    v_to timestamptz := coalesce(p_to, now() + interval '1 day');
    v_biller text := btrim(coalesce(p_biller, ''));
    v_q text := btrim(coalesce(p_search, ''));
    v_lim integer := least(greatest(coalesce(p_limit, 50), 1), 200);
    v_off integer := greatest(coalesce(p_offset, 0), 0);
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;

    select * into v_me from public.profiles where public.profiles.id = auth.uid() limit 1;
    if v_me.id is null or v_me.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_me.role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'Unauthorized role';
    end if;
    if v_me.role = 'SUPERVISOR'::public.user_role and v_me.ulp_id is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;
    if v_from >= v_to then
        return;
    end if;

    return query
    select
        l.id,
        coalesce(l.biller_id, p.biller_id),
        coalesce(l.username, p.username),
        coalesce(l.full_name, p.full_name),
        coalesce(u.name, p.ulp_id),
        l.transaction_id,
        l.customer_id,
        l.customer_name,
        l.period,
        l.category,
        l.amount,
        l.admin_bank,
        l.penalty,
        l.total_amount,
        l.payment_method,
        l.payment_status,
        l.stand_meter,
        l.tarif_daya,
        l.meter_no,
        l.printed_at,
        l.recorded_at,
        l.app_version,
        l.paper_width,
        count(*) over () as total_count
    from public.invoice_print_logs l
    join public.profiles p on p.id = l.profile_id
    left join public.ulps u on u.id::text = p.ulp_id
    where p.role = 'BILLER'::public.user_role
      and l.printed_at >= v_from
      and l.printed_at < v_to
      and (
          (v_me.role = 'ADMIN'::public.user_role and v_me.ulp_id is null)
          or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id
      )
      and (
          v_biller = ''
          or l.biller_id = v_biller
          or l.username = v_biller
          or l.profile_id::text = v_biller
      )
      and (
          v_q = ''
          or l.customer_id ilike '%' || v_q || '%'
          or coalesce(l.customer_name, '') ilike '%' || v_q || '%'
          or l.transaction_id ilike '%' || v_q || '%'
      )
    order by l.printed_at desc, l.id desc
    limit v_lim offset v_off;
end;
$$;

revoke all on function public.admin_invoice_print_logs(
    timestamptz, timestamptz, text, text, integer, integer
) from public, anon;
grant execute on function public.admin_invoice_print_logs(
    timestamptz, timestamptz, text, text, integer, integer
) to authenticated;

-- ---------------------------------------------------------------------------------
-- 4. RETENSI 1 TAHUN
-- ---------------------------------------------------------------------------------
create or replace function public.prune_invoice_print_logs()
returns integer
language plpgsql
security definer
set search_path = public
as $$
declare
    v_deleted integer;
begin
    delete from public.invoice_print_logs
    where printed_at < now() - interval '1 year';
    get diagnostics v_deleted = row_count;
    return v_deleted;
end;
$$;

revoke all on function public.prune_invoice_print_logs() from public, anon, authenticated;

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        if exists (select 1 from cron.job where jobname = 'invoice-print-logs-prune') then
            perform cron.unschedule('invoice-print-logs-prune');
        end if;
        perform cron.schedule(
            'invoice-print-logs-prune',
            '30 3 * * *',
            $cmd$select public.prune_invoice_print_logs();$cmd$
        );
    end if;
exception when others then
    raise notice 'Cron retensi log cetak tidak dapat dijadwalkan: %', sqlerrm;
end $$;

commit;
