-- ============================================================================================
-- PHASE 72 - PUSAT OPERASIONAL ADMIN (MONITORING + RUNBOOK TERKONTROL + AUDIT INTEGRITAS)
-- --------------------------------------------------------------------------------------------
-- Sifat perubahan: ADITIF. Tidak mengubah tabel bisnis (customers/billings/payments), tidak
-- mengubah status/nominal tagihan, tidak menyentuh Role Biller, dan tidak menambah index pada
-- tabel bisnis. Semua RPC baru bersifat read-only kecuali:
--   * admin_request_runbook  -> menulis SATU baris antrean yang dieksekusi collector VPS
--   * admin_cancel_runbook   -> membatalkan permintaan yang belum dieksekusi
--   * admin_update_monitoring_settings -> hanya ambang alert, bukan data bisnis
--
-- Eksekusi runbook TIDAK dilakukan dari database. Collector VPS mengambil permintaan PENDING
-- dengan service role, memeriksa prasyarat, menjalankan runbook yang diizinkan, lalu menulis
-- hasil + verifikasi kembali ke baris yang sama. Aplikasi Android tidak pernah menyimpan
-- kredensial VPS dan tidak dapat mengirim perintah shell bebas.
-- ============================================================================================

-- --------------------------------------------------------------------------------------------
-- 1. AMBANG MONITORING (satu baris konfigurasi; nilai awal sesuai kebijakan operasional)
-- --------------------------------------------------------------------------------------------
create table if not exists public.admin_monitoring_settings (
    id                  smallint primary key default 1 check (id = 1),
    cpu_warn_pct        integer not null default 85 check (cpu_warn_pct between 1 and 100),
    ram_warn_pct        integer not null default 85 check (ram_warn_pct between 1 and 100),
    disk_warn_pct       integer not null default 80 check (disk_warn_pct between 1 and 100),
    disk_free_min_pct   integer not null default 15 check (disk_free_min_pct between 1 and 100),
    snapshot_retention_days integer not null default 14 check (snapshot_retention_days between 1 and 90),
    polling_seconds     integer not null default 120 check (polling_seconds between 30 and 3600),
    updated_by          uuid,
    updated_at          timestamptz not null default now()
);

insert into public.admin_monitoring_settings (id) values (1)
on conflict (id) do nothing;

comment on table public.admin_monitoring_settings is
    'Ambang alert monitoring Admin. Tidak memengaruhi aturan billing atau Role Biller.';

alter table public.admin_monitoring_settings enable row level security;
revoke all on public.admin_monitoring_settings from anon, authenticated;
grant all on public.admin_monitoring_settings to service_role;

-- --------------------------------------------------------------------------------------------
-- 2. ANTREAN RUNBOOK TERKONTROL
-- --------------------------------------------------------------------------------------------
create table if not exists public.admin_ops_requests (
    id           uuid primary key default gen_random_uuid(),
    runbook      text not null,
    target       text,
    risk_level   text not null default 'L1' check (risk_level in ('L1', 'L2', 'L3')),
    params       jsonb not null default '{}'::jsonb,
    status       text not null default 'PENDING'
                 check (status in ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'CANCELLED', 'REJECTED')),
    requested_by uuid not null,
    requested_at timestamptz not null default now(),
    approved_by  uuid,
    approved_at  timestamptz,
    started_at   timestamptz,
    finished_at  timestamptz,
    result       jsonb,
    verification jsonb,
    error        text
);

create index if not exists admin_ops_requests_pending_idx
    on public.admin_ops_requests (status, requested_at)
    where status in ('PENDING', 'RUNNING');
create index if not exists admin_ops_requests_history_idx
    on public.admin_ops_requests (requested_at desc);

comment on table public.admin_ops_requests is
    'Antrean perbaikan terotorisasi. Hanya collector VPS (service role) yang mengeksekusi.';

alter table public.admin_ops_requests enable row level security;
revoke all on public.admin_ops_requests from anon, authenticated;
grant all on public.admin_ops_requests to service_role;

-- --------------------------------------------------------------------------------------------
-- 3. HELPER OTORISASI (tidak pernah dieksekusi anon)
-- --------------------------------------------------------------------------------------------
create or replace function public.admin_assert_access(p_allow_supervisor boolean default false)
returns text
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_uid  uuid := auth.uid();
    v_role text;
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;

    select upper(coalesce(p.role::text, '')) into v_role
    from public.profiles p
    where p.id = v_uid and p.active = true
    limit 1;

    if v_role = 'ADMIN' then
        return v_role;
    end if;
    if p_allow_supervisor and v_role = 'SUPERVISOR' then
        return v_role;
    end if;

    raise exception 'FORBIDDEN_NOT_ADMIN' using errcode = '42501';
end $$;

revoke all on function public.admin_assert_access(boolean) from public, anon;
grant execute on function public.admin_assert_access(boolean) to authenticated;

-- --------------------------------------------------------------------------------------------
-- 4. HITUNGAN OPERASIONAL (angka dashboard dari DATABASE, bukan cache perangkat)
-- --------------------------------------------------------------------------------------------
create or replace function public.admin_get_operational_counts(p_period text default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_period text := nullif(btrim(coalesce(p_period, '')), '');
    v_result jsonb;
begin
    perform public.admin_assert_access(true); -- ADMIN + SUPERVISOR (read-only)

    if v_period is null then
        select max(period) into v_period
        from public.billings
        where period ~ '^[0-9]{6}$';
    end if;

    select jsonb_build_object(
        'period', v_period,
        'customers_total', (select count(*) from public.customers),
        'customers_active', (select count(*) from public.customers where upper(status) = 'ACTIVE'),
        'billings_total', (select count(*) from public.billings),
        'billings_period', (select count(*) from public.billings where period = v_period),
        'paid_period', (select count(*) from public.billings where period = v_period and status = 'PAID'),
        'unpaid_period', (select count(*) from public.billings where period = v_period and status <> 'PAID'),
        'rptag_period', (select coalesce(sum(amount), 0) from public.billings where period = v_period),
        'unpaid_rptag_period', (select coalesce(sum(amount), 0) from public.billings where period = v_period and status <> 'PAID'),
        'billers_active', (select count(*) from public.profiles where role = 'BILLER' and active = true),
        'admins_active', (select count(*) from public.profiles where role = 'ADMIN' and active = true),
        'sync_running', (select count(*) from public.sync_jobs where upper(status) = 'RUNNING'),
        'sync_failed_24h', (select count(*) from public.sync_jobs where upper(status) = 'FAILED' and created_at > now() - interval '24 hours'),
        'retry_pending', (select count(*) from public.pitu_sync_retry_queue where status = 'PENDING'),
        'retry_dead', (select count(*) from public.pitu_sync_retry_queue where status = 'DEAD'),
        'staging_pending', (
            select count(*)
            from public.billing_master_staging s
            join public.customers c on c.id_pelanggan = s.idpel
            where s.imported_at < now() - interval '24 hours'
              and not exists (
                  select 1 from public.billings b
                  where b.customer_id = c.id and b.period = s.period
              )
        ),
        'last_inquiry_at', (select max(last_queried_at) from public.pitu_inquiry_audit),
        'last_sync_at', (select max(completed_at) from public.sync_jobs where upper(status) in ('COMPLETED', 'COMPLETED_WITH_ERRORS')),
        'last_billing_update_at', (select max(updated_at) from public.billings),
        'last_health_capture_at', (select max(captured_at) from public.system_health_snapshots),
        'generated_at', now()
    ) into v_result;

    return v_result;
end $$;

revoke all on function public.admin_get_operational_counts(text) from public, anon;
grant execute on function public.admin_get_operational_counts(text) to authenticated;

-- --------------------------------------------------------------------------------------------
-- 5. AUDIT INTEGRITAS READ-ONLY (temuan + sampel aman, tanpa memperbaiki otomatis)
-- --------------------------------------------------------------------------------------------
create or replace function public.admin_run_integrity_audit()
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_findings jsonb := '[]'::jsonb;
    v_issues   integer := 0;
    v_checked  timestamptz := now();
begin
    perform public.admin_assert_access(false); -- ADMIN saja

    -- Batas aman: audit tidak boleh menggantung dan membebani produksi.
    set local statement_timeout = '15s';

    v_findings := v_findings || jsonb_build_object(
        'code', 'ORPHAN_BILLING',
        'label', 'Billing tanpa pelanggan',
        'severity', 'HIGH',
        'count', (select count(*) from public.billings b left join public.customers c on c.id = b.customer_id where c.id is null),
        'detail', 'Baris billing tidak memiliki customer_id yang valid.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select b.id::text as id from public.billings b
                left join public.customers c on c.id = b.customer_id
                where c.id is null limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'DUPLICATE_IDPEL',
        'label', 'IDPEL duplikat',
        'severity', 'HIGH',
        'count', (select count(*) from (select id_pelanggan from public.customers group by 1 having count(*) > 1) d),
        'detail', 'Satu IDPEL memiliki lebih dari satu baris pelanggan.',
        'sample', coalesce((
            select jsonb_agg(d.idpel) from (
                select id_pelanggan as idpel from public.customers
                group by 1 having count(*) > 1 limit 5
            ) d
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'INVALID_PERIOD',
        'label', 'Periode billing tidak valid',
        'severity', 'MEDIUM',
        'count', (select count(*) from public.billings where period !~ '^[0-9]{6}$'),
        'detail', 'Periode harus berformat YYYYMM (6 digit).',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.billings
                where period !~ '^[0-9]{6}$' limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'NEGATIVE_NOMINAL',
        'label', 'Nominal billing negatif',
        'severity', 'HIGH',
        'count', (select count(*) from public.billings where amount < 0 or admin_bank < 0 or penalty < 0),
        'detail', 'RPTAG, admin bank, atau denda bernilai negatif.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.billings
                where amount < 0 or admin_bank < 0 or penalty < 0 limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'PAID_NO_AMOUNT',
        'label', 'PAID tanpa nominal valid',
        'severity', 'HIGH',
        'count', (select count(*) from public.billings where status = 'PAID' and (total_amount is null or total_amount <= 0)),
        'detail', 'Status PAID tidak boleh dianggap lunas tanpa nominal yang valid.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.billings
                where status = 'PAID' and (total_amount is null or total_amount <= 0) limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'PAID_NOMINAL_UNAVAILABLE',
        'label', 'PAID dengan nominal belum tersedia',
        'severity', 'MEDIUM',
        'count', (select count(*) from public.billings where status = 'PAID' and nominal_status = 'UNAVAILABLE'),
        'detail', 'Nominal sumber belum tersedia; status pembayaran perlu diverifikasi.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.billings
                where status = 'PAID' and nominal_status = 'UNAVAILABLE' limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'SYNC_STUCK',
        'label', 'Job sinkronisasi berjalan terlalu lama',
        'severity', 'MEDIUM',
        'count', (select count(*) from public.sync_jobs where upper(status) = 'RUNNING' and started_at < now() - interval '15 minutes'),
        'detail', 'Job RUNNING lebih dari 15 menit; periksa worker sebelum retry.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.sync_jobs
                where upper(status) = 'RUNNING' and started_at < now() - interval '15 minutes' limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'RETRY_PENDING_OLD',
        'label', 'Retry queue menua',
        'severity', 'MEDIUM',
        'count', (select count(*) from public.pitu_sync_retry_queue where status = 'PENDING' and created_at < now() - interval '1 hour'),
        'detail', 'Permintaan retry PENDING lebih dari 1 jam.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.pitu_sync_retry_queue
                where status = 'PENDING' and created_at < now() - interval '1 hour' limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'RETRY_DEAD',
        'label', 'Retry terminal (DEAD)',
        'severity', 'LOW',
        'count', (select count(*) from public.pitu_sync_retry_queue where status = 'DEAD'),
        'detail', 'Retry yang berhenti permanen; tinjau penyebab sebelum membuat job baru.',
        'sample', coalesce((
            select jsonb_agg(s.id) from (
                select id::text as id from public.pitu_sync_retry_queue
                where status = 'DEAD' order by updated_at desc limit 5
            ) s
        ), '[]'::jsonb)
    );

    v_findings := v_findings || jsonb_build_object(
        'code', 'STAGING_UNPROCESSED',
        'label', 'Staging belum menjadi billing',
        'severity', 'MEDIUM',
        'count', (
            select count(*)
            from public.billing_master_staging s
            join public.customers c on c.id_pelanggan = s.idpel
            where s.imported_at < now() - interval '24 hours'
              and not exists (
                  select 1 from public.billings b
                  where b.customer_id = c.id and b.period = s.period
              )
        ),
        'detail', 'Baris staging lama tanpa billing pasangan (IDPEL + periode).',
        'sample', coalesce((
            select jsonb_agg(s.idpel) from (
                select s.idpel
                from public.billing_master_staging s
                join public.customers c on c.id_pelanggan = s.idpel
                where s.imported_at < now() - interval '24 hours'
                  and not exists (
                      select 1 from public.billings b
                      where b.customer_id = c.id and b.period = s.period
                  )
                limit 5
            ) s
        ), '[]'::jsonb)
    );

    select count(*) into v_issues
    from jsonb_array_elements(v_findings) f
    where (f->>'count')::bigint > 0;

    -- Catat bahwa audit dijalankan (bukan hasil temuan detail) untuk riwayat Admin.
    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values (
        'ADMIN_INTEGRITY_AUDIT',
        auth.uid(),
        'system',
        'integrity',
        jsonb_build_object(
            'module', 'Pusat Operasional',
            'result', case when v_issues = 0 then 'OK' else 'WARN' end,
            'note', v_issues || ' kategori temuan berisi data'
        )::text
    );

    return jsonb_build_object(
        'checked_at', v_checked,
        'findings', v_findings,
        'total_issues', v_issues
    );
end $$;

revoke all on function public.admin_run_integrity_audit() from public, anon;
grant execute on function public.admin_run_integrity_audit() to authenticated;

-- --------------------------------------------------------------------------------------------
-- 6. RUNBOOK: permintaan, daftar, pembatalan
-- --------------------------------------------------------------------------------------------
create or replace function public.admin_request_runbook(
    p_runbook text,
    p_target text default null,
    p_params jsonb default '{}'::jsonb,
    p_confirmed boolean default false
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_uid     uuid := auth.uid();
    v_runbook text := lower(btrim(coalesce(p_runbook, '')));
    v_risk    text;
    v_id      uuid;
    v_role    text;
begin
    v_role := public.admin_assert_access(false);

    if v_runbook not in ('refresh_health', 'probe_services', 'restart_worker') then
        raise exception 'RUNBOOK_NOT_ALLOWED' using errcode = '22023';
    end if;

    v_risk := case when v_runbook = 'restart_worker' then 'L2' else 'L1' end;

    if v_risk = 'L2' and p_confirmed is not true then
        raise exception 'CONFIRMATION_REQUIRED' using errcode = '22023';
    end if;

    -- Cegah permintaan ganda untuk runbook yang sama dalam 5 menit terakhir.
    if exists (
        select 1 from public.admin_ops_requests
        where runbook = v_runbook
          and status in ('PENDING', 'RUNNING')
          and requested_at > now() - interval '5 minutes'
    ) then
        raise exception 'RUNBOOK_ALREADY_QUEUED' using errcode = '22023';
    end if;

    insert into public.admin_ops_requests (runbook, target, risk_level, params, requested_by, approved_by, approved_at)
    values (
        v_runbook,
        nullif(btrim(coalesce(p_target, '')), ''),
        v_risk,
        coalesce(p_params, '{}'::jsonb),
        v_uid,
        case when v_risk = 'L2' then v_uid else null end,
        case when v_risk = 'L2' then now() else null end
    )
    returning id into v_id;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values (
        'ADMIN_RUNBOOK_REQUEST',
        v_uid,
        'admin_ops_requests',
        v_id::text,
        jsonb_build_object(
            'module', 'Pusat Operasional',
            'result', 'OK',
            'note', v_runbook || ' (' || v_risk || ')'
        )::text
    );

    return jsonb_build_object(
        'id', v_id,
        'runbook', v_runbook,
        'risk_level', v_risk,
        'status', 'PENDING',
        'requested_at', now()
    );
end $$;

revoke all on function public.admin_request_runbook(text, text, jsonb, boolean) from public, anon;
grant execute on function public.admin_request_runbook(text, text, jsonb, boolean) to authenticated;

create or replace function public.admin_list_ops_requests(p_limit integer default 30)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_lim integer := least(greatest(coalesce(p_limit, 30), 1), 100);
begin
    perform public.admin_assert_access(false);

    return coalesce((
        select jsonb_agg(to_jsonb(x) order by x.requested_at desc)
        from (
            select
                r.id::text,
                r.runbook,
                r.target,
                r.risk_level,
                r.params,
                r.status,
                r.requested_by::text,
                coalesce(nullif(pf.full_name, ''), pf.username, 'Admin') as requested_by_name,
                r.requested_at,
                r.started_at,
                r.finished_at,
                r.result,
                r.verification,
                r.error
            from public.admin_ops_requests r
            left join public.profiles pf on pf.id = r.requested_by
            order by r.requested_at desc
            limit v_lim
        ) x
    ), '[]'::jsonb);
end $$;

revoke all on function public.admin_list_ops_requests(integer) from public, anon;
grant execute on function public.admin_list_ops_requests(integer) to authenticated;

create or replace function public.admin_cancel_runbook(p_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_uid uuid := auth.uid();
begin
    perform public.admin_assert_access(false);

    update public.admin_ops_requests
    set status = 'CANCELLED', finished_at = now(), error = 'Dibatalkan oleh Admin.'
    where id = p_id and status = 'PENDING';

    if not found then
        return false;
    end if;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values ('ADMIN_RUNBOOK_CANCEL', v_uid, 'admin_ops_requests', p_id::text,
            jsonb_build_object('module', 'Pusat Operasional', 'result', 'OK', 'note', 'dibatalkan')::text);

    return true;
end $$;

revoke all on function public.admin_cancel_runbook(uuid) from public, anon;
grant execute on function public.admin_cancel_runbook(uuid) to authenticated;

-- --------------------------------------------------------------------------------------------
-- 7. PENGATURAN AMBANG (baca semua admin; ubah ADMIN saja)
-- --------------------------------------------------------------------------------------------
create or replace function public.admin_get_monitoring_settings()
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
begin
    perform public.admin_assert_access(true);

    return (
        select to_jsonb(x)
        from (
            select cpu_warn_pct, ram_warn_pct, disk_warn_pct, disk_free_min_pct,
                   snapshot_retention_days, polling_seconds, updated_at
            from public.admin_monitoring_settings where id = 1
        ) x
    );
end $$;

revoke all on function public.admin_get_monitoring_settings() from public, anon;
grant execute on function public.admin_get_monitoring_settings() to authenticated;

create or replace function public.admin_update_monitoring_settings(
    p_cpu_warn_pct integer,
    p_ram_warn_pct integer,
    p_disk_warn_pct integer,
    p_disk_free_min_pct integer,
    p_snapshot_retention_days integer,
    p_polling_seconds integer
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_uid uuid := auth.uid();
begin
    perform public.admin_assert_access(false);

    if p_cpu_warn_pct not between 1 and 100
       or p_ram_warn_pct not between 1 and 100
       or p_disk_warn_pct not between 1 and 100
       or p_disk_free_min_pct not between 1 and 100
       or p_snapshot_retention_days not between 1 and 90
       or p_polling_seconds not between 30 and 3600 then
        raise exception 'INVALID_SETTINGS' using errcode = '22023';
    end if;

    update public.admin_monitoring_settings
    set cpu_warn_pct = p_cpu_warn_pct,
        ram_warn_pct = p_ram_warn_pct,
        disk_warn_pct = p_disk_warn_pct,
        disk_free_min_pct = p_disk_free_min_pct,
        snapshot_retention_days = p_snapshot_retention_days,
        polling_seconds = p_polling_seconds,
        updated_by = v_uid,
        updated_at = now()
    where id = 1;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values ('ADMIN_MONITORING_SETTINGS', v_uid, 'admin_monitoring_settings', '1',
            jsonb_build_object(
                'module', 'Konfigurasi Sistem',
                'result', 'OK',
                'note', format('cpu=%s ram=%s disk=%s free_min=%s retention=%s poll=%s',
                               p_cpu_warn_pct, p_ram_warn_pct, p_disk_warn_pct,
                               p_disk_free_min_pct, p_snapshot_retention_days, p_polling_seconds)
            )::text);

    return public.admin_get_monitoring_settings();
end $$;

revoke all on function public.admin_update_monitoring_settings(integer, integer, integer, integer, integer, integer) from public, anon;
grant execute on function public.admin_update_monitoring_settings(integer, integer, integer, integer, integer, integer) to authenticated;

-- --------------------------------------------------------------------------------------------
-- 8. RELOAD SKEMA POSTGREST
-- --------------------------------------------------------------------------------------------
notify pgrst, 'reload schema';

-- --------------------------------------------------------------------------------------------
-- VERIFIKASI (read-only)
-- --------------------------------------------------------------------------------------------
select
    'phase_72 verifikasi' as langkah,
    to_regclass('public.admin_monitoring_settings') as tabel_settings,
    to_regclass('public.admin_ops_requests') as tabel_runbook,
    to_regprocedure('public.admin_get_operational_counts(text)') as rpc_counts,
    to_regprocedure('public.admin_run_integrity_audit()') as rpc_audit,
    to_regprocedure('public.admin_request_runbook(text,text,jsonb,boolean)') as rpc_request,
    to_regprocedure('public.admin_list_ops_requests(integer)') as rpc_list,
    to_regprocedure('public.admin_cancel_runbook(uuid)') as rpc_cancel,
    to_regprocedure('public.admin_get_monitoring_settings()') as rpc_settings,
    to_regprocedure('public.admin_update_monitoring_settings(integer,integer,integer,integer,integer,integer)') as rpc_update_settings;
