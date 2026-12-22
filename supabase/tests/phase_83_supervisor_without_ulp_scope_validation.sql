-- =============================================================================
-- PHASE 83 — SUPERVISOR WITHOUT ULP: STAGING VALIDATION
-- =============================================================================
-- STAGING ONLY. Do not run this against production or any live database.
--
-- This script does NOT apply phase 83. Apply phase 83 to staging first:
--
--   psql "$STAGING_DATABASE_URL" -v ON_ERROR_STOP=1 \
--     -f supabase/migrations/phase_83_supervisor_without_ulp_scope.sql
--
-- Then run this validation script:
--
--   psql "$STAGING_DATABASE_URL" -v ON_ERROR_STOP=1 -v STAGING_OK=1 \
--     -f supabase/tests/phase_83_supervisor_without_ulp_scope_validation.sql
--
-- The script creates fixture ULPs, billers, auth users, profiles, customers,
-- billings, and audit rows inside one transaction, runs all assertions, and
-- rolls back everything. It requires a staging migration/superuser role that
-- can insert into auth.users. No test data or grants are committed.
-- =============================================================================

\set ON_ERROR_STOP on

begin;

-- Hard gate: refuse to continue unless the caller explicitly marks the target
-- database as staging with -v STAGING_OK=1.
select set_config('bmax.phase83.staging_ok', :'STAGING_OK', true);

do $$
begin
    if current_setting('bmax.phase83.staging_ok', true)
       is distinct from '1' then
        raise exception
            'REFUSED: phase 83 validation is staging-only; pass -v STAGING_OK=1';
    end if;
end $$;

\echo 'PHASE 83: creating isolated staging fixtures'

-- Fixed IDs keep the assertions deterministic. They are created only inside
-- this transaction and are removed by the final ROLLBACK.
insert into public.ulps (id, code, name, active)
values
    ('83000000-0000-4000-8000-0000000000a1', 'P83-A', 'PHASE83 ULP A', true),
    ('83000000-0000-4000-8000-0000000000a2', 'P83-B', 'PHASE83 ULP B', true);

-- validate_billing_ownership() rejects customers without a biller. These
-- biller rows also satisfy the billing FK and back the BILLER-A persona.
insert into public.billers (id, code, name, username, active, ulp_id)
values
    ('83000000-0000-4000-8000-0000000000b1',
     'P83-BILLER-A', 'PHASE83 BILLER A', 'phase83.biller.a', true,
     '83000000-0000-4000-8000-0000000000a1'),
    ('83000000-0000-4000-8000-0000000000b2',
     'P83-BILLER-B', 'PHASE83 BILLER B', 'phase83.biller.b', true,
     '83000000-0000-4000-8000-0000000000a2');

insert into auth.users (
    instance_id, id, aud, role, email, email_confirmed_at,
    raw_app_meta_data, raw_user_meta_data, created_at, updated_at
)
values
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000001',
     'authenticated', 'authenticated', 'phase83+sup-no-ulp@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now()),
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000002',
     'authenticated', 'authenticated', 'phase83+sup-a@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now()),
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000003',
     'authenticated', 'authenticated', 'phase83+admin-global@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now()),
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000004',
     'authenticated', 'authenticated', 'phase83+admin-a@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now()),
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000005',
     'authenticated', 'authenticated', 'phase83+biller-a@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now()),
    ('00000000-0000-0000-0000-000000000000',
     '83000000-0000-4000-8000-000000000006',
     'authenticated', 'authenticated', 'phase83+sup-b@example.test',
     now(), '{"provider":"email","providers":["email"]}', '{}', now(), now());

insert into public.profiles
    (id, email, full_name, role, ulp_id, biller_id, active, username)
values
    ('83000000-0000-4000-8000-000000000001',
     'phase83+sup-no-ulp@example.test', 'PHASE83 SUP NO ULP',
     'SUPERVISOR'::public.user_role, null, null, true, 'phase83.sup.no.ulp'),
    ('83000000-0000-4000-8000-000000000002',
     'phase83+sup-a@example.test', 'PHASE83 SUP A',
     'SUPERVISOR'::public.user_role,
     '83000000-0000-4000-8000-0000000000a1', null, true, 'phase83.sup.a'),
    ('83000000-0000-4000-8000-000000000003',
     'phase83+admin-global@example.test', 'PHASE83 ADMIN GLOBAL',
     'ADMIN'::public.user_role, null, null, true, 'phase83.admin.global'),
    ('83000000-0000-4000-8000-000000000004',
     'phase83+admin-a@example.test', 'PHASE83 ADMIN A',
     'ADMIN'::public.user_role,
     '83000000-0000-4000-8000-0000000000a1', null, true, 'phase83.admin.a'),
    ('83000000-0000-4000-8000-000000000005',
     'phase83+biller-a@example.test', 'PHASE83 BILLER A',
     'BILLER'::public.user_role,
     '83000000-0000-4000-8000-0000000000a1', 'phase83.biller.a', true,
     'phase83.biller.a'),
    ('83000000-0000-4000-8000-000000000006',
     'phase83+sup-b@example.test', 'PHASE83 SUP B',
     'SUPERVISOR'::public.user_role,
     '83000000-0000-4000-8000-0000000000a2', null, true, 'phase83.sup.b');

insert into public.customers
    (id, id_pelanggan, nama, alamat, tarif, daya, status, ulp_id, biller_id,
     wilayah)
values
    ('83000000-0000-4000-8000-000000000101', 'P83-A1',
     'PHASE83 CUSTOMER A1', 'Alamat A1', 'R1', 900, 'ACTIVE',
     '83000000-0000-4000-8000-0000000000a1', 'phase83.biller.a',
     'PHASE83-A'),
    ('83000000-0000-4000-8000-000000000102', 'P83-A2',
     'PHASE83 CUSTOMER A2', 'Alamat A2', 'R1', 900, 'ACTIVE',
     '83000000-0000-4000-8000-0000000000a1', 'phase83.biller.a',
     'PHASE83-A'),
    ('83000000-0000-4000-8000-000000000103', 'P83-B1',
     'PHASE83 CUSTOMER B1', 'Alamat B1', 'R1', 1300, 'ACTIVE',
     '83000000-0000-4000-8000-0000000000a2', 'phase83.biller.b',
     'PHASE83-B');

insert into public.billings
    (id, customer_id, period, amount, admin_bank, status, category,
     ulp_id, biller_id, source, penalty, total_amount, nominal_status,
     irisan_kind, version)
values
    ('83000000-0000-4000-8000-000000000201',
     '83000000-0000-4000-8000-000000000101', '209912', 100000, 5000,
     'PAID', 'PREVENTIF',
     '83000000-0000-4000-8000-0000000000a1', 'phase83.biller.a',
     'MANUAL', 2000, 107000, 'AVAILABLE', 'NORMAL', 1),
    ('83000000-0000-4000-8000-000000000202',
     '83000000-0000-4000-8000-000000000102', '209912', 200000, 0,
     'UNPAID', 'PREVENTIF',
     '83000000-0000-4000-8000-0000000000a1', 'phase83.biller.a',
     'MANUAL', 0, 200000, 'AVAILABLE', 'NORMAL', 1),
    ('83000000-0000-4000-8000-000000000203',
     '83000000-0000-4000-8000-000000000103', '209912', 300000, 0,
     'PAID', 'PREVENTIF',
     '83000000-0000-4000-8000-0000000000a2', 'phase83.biller.b',
     'MANUAL', 0, 300000, 'AVAILABLE', 'NORMAL', 1);

insert into public.audit_logs (action, user_id, entity, entity_id, details, ulp_id)
values
    ('PHASE83_AUDIT_A', '83000000-0000-4000-8000-000000000002',
     'phase83', 'a1', '{"module":"phase83"}',
     '83000000-0000-4000-8000-0000000000a1'),
    ('PHASE83_AUDIT_B', '83000000-0000-4000-8000-000000000006',
     'phase83', 'b1', '{"module":"phase83"}',
     '83000000-0000-4000-8000-0000000000a2');

-- -----------------------------------------------------------------------------
-- 1. Profiles RLS — SUPERVISOR without ULP sees only itself
-- -----------------------------------------------------------------------------
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000001","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_count integer;
begin
    select count(*) into v_count from public.profiles;
    if v_count <> 1 then
        raise exception 'SUP-NO-ULP expected 1 visible profile, got %', v_count;
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000001'::uuid
    ) then
        raise exception 'SUP-NO-ULP cannot read its own profile';
    end if;

    if exists (
        select 1 from public.profiles
        where id in (
            '83000000-0000-4000-8000-000000000002'::uuid,
            '83000000-0000-4000-8000-000000000003'::uuid,
            '83000000-0000-4000-8000-000000000004'::uuid,
            '83000000-0000-4000-8000-000000000006'::uuid
        )
    ) then
        raise exception 'SUP-NO-ULP can read another staff profile';
    end if;
end $$;

-- -----------------------------------------------------------------------------
-- 2. RPC guards — every affected RPC must raise 42501 for SUP-NO-ULP
-- -----------------------------------------------------------------------------
do $$
begin
    begin
        perform public.admin_get_operational_counts('209912');
        raise exception 'EXPECTED_42501 admin_get_operational_counts';
    exception
        when sqlstate '42501' then
            if sqlerrm <> 'FORBIDDEN_ULP_SCOPE' then
                raise exception 'Unexpected 42501 message: %', sqlerrm;
            end if;
    end;

    begin
        perform * from public.admin_tagihan_per_wilayah('209912');
        raise exception 'EXPECTED_42501 admin_tagihan_per_wilayah';
    exception
        when sqlstate '42501' then
            if sqlerrm <> 'FORBIDDEN_ULP_SCOPE' then
                raise exception 'Unexpected 42501 message: %', sqlerrm;
            end if;
    end;

    begin
        perform * from public.admin_tagihan_biller_per_wilayah('', '209912');
        raise exception 'EXPECTED_42501 admin_tagihan_biller_per_wilayah';
    exception
        when sqlstate '42501' then
            if sqlerrm <> 'FORBIDDEN_ULP_SCOPE' then
                raise exception 'Unexpected 42501 message: %', sqlerrm;
            end if;
    end;

    begin
        perform * from public.admin_list_audit_logs('', 10, 0);
        raise exception 'EXPECTED_42501 admin_list_audit_logs';
    exception
        when sqlstate '42501' then
            if sqlerrm <> 'FORBIDDEN_ULP_SCOPE' then
                raise exception 'Unexpected 42501 message: %', sqlerrm;
            end if;
    end;

    begin
        perform * from public.search_global_customers('PHASE83', 10, 0);
        raise exception 'EXPECTED_42501 search_global_customers';
    exception
        when sqlstate '42501' then
            if sqlerrm <> 'FORBIDDEN_ULP_SCOPE' then
                raise exception 'Unexpected 42501 message: %', sqlerrm;
            end if;
    end;
end $$;

\echo 'PASS: SUP-NO-ULP profile isolation and five 42501 RPC guards'

-- -----------------------------------------------------------------------------
-- 3. Profiles RLS — scoped SUPERVISOR and ADMIN
-- -----------------------------------------------------------------------------
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000002","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
begin
    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000002'::uuid
    ) then
        raise exception 'SUP-A cannot read its own profile';
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000004'::uuid
    ) then
        raise exception 'SUP-A cannot read ADMIN-A profile';
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000005'::uuid
    ) then
        raise exception 'SUP-A cannot read BILLER-A profile';
    end if;

    if exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000003'::uuid
    ) then
        raise exception 'SUP-A can read the global ADMIN profile';
    end if;

    if exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000001'::uuid
    ) then
        raise exception 'SUP-A can read the unassigned SUPERVISOR profile';
    end if;

    if exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000006'::uuid
    ) then
        raise exception 'SUP-A can read the SUPERVISOR profile in ULP B';
    end if;
end $$;

reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000004","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
begin
    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000004'::uuid
    ) then
        raise exception 'ADMIN-A cannot read its own profile';
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000002'::uuid
    ) then
        raise exception 'ADMIN-A cannot read SUP-A profile';
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000005'::uuid
    ) then
        raise exception 'ADMIN-A cannot read BILLER-A profile';
    end if;

    if exists (
        select 1 from public.profiles
        where id in (
            '83000000-0000-4000-8000-000000000003'::uuid,
            '83000000-0000-4000-8000-000000000001'::uuid,
            '83000000-0000-4000-8000-000000000006'::uuid
        )
    ) then
        raise exception 'ADMIN-A can read a profile outside its ULP scope';
    end if;
end $$;

reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000003","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
begin
    if (
        select count(*) from public.profiles
        where id in (
            '83000000-0000-4000-8000-000000000001'::uuid,
            '83000000-0000-4000-8000-000000000002'::uuid,
            '83000000-0000-4000-8000-000000000003'::uuid,
            '83000000-0000-4000-8000-000000000004'::uuid,
            '83000000-0000-4000-8000-000000000005'::uuid,
            '83000000-0000-4000-8000-000000000006'::uuid
        )
    ) <> 6 then
        raise exception 'ADMIN-GLOBAL cannot read all six staging personas';
    end if;
end $$;

reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000005","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_count integer;
begin
    select count(*) into v_count from public.profiles;
    if v_count <> 1 then
        raise exception 'BILLER-A expected 1 visible profile, got %', v_count;
    end if;

    if not exists (
        select 1 from public.profiles
        where id = '83000000-0000-4000-8000-000000000005'::uuid
    ) then
        raise exception 'BILLER-A cannot read its own profile';
    end if;
end $$;

\echo 'PASS: profiles policy for SUP-A, ADMIN-A, ADMIN-GLOBAL, and BILLER-A'

-- -----------------------------------------------------------------------------
-- 4. SUPERVISOR with ULP — positive RPC regression
-- -----------------------------------------------------------------------------
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000002","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_counts jsonb;
    v_direct_count bigint;
    v_direct_amount numeric;
    v_a bigint;
    v_b bigint;
begin
    select public.admin_get_operational_counts('209912') into v_counts;

    select count(*) into v_direct_count from public.customers;
    if (v_counts ->> 'customers_total')::bigint <> v_direct_count then
        raise exception
            'SUP-A customers_total (%) does not match scoped RLS count (%)',
            v_counts ->> 'customers_total', v_direct_count;
    end if;

    select count(*) into v_direct_count
    from public.billings where period = '209912';
    if (v_counts ->> 'billings_period')::bigint <> v_direct_count then
        raise exception
            'SUP-A billings_period (%) does not match scoped RLS count (%)',
            v_counts ->> 'billings_period', v_direct_count;
    end if;

    select coalesce(sum(amount), 0) into v_direct_amount
    from public.billings where period = '209912';
    if (v_counts ->> 'rptag_period')::numeric <> v_direct_amount then
        raise exception
            'SUP-A rptag_period (%) does not match scoped RLS sum (%)',
            v_counts ->> 'rptag_period', v_direct_amount;
    end if;

    select
        count(*) filter (where wilayah = 'PHASE83-A'),
        count(*) filter (where wilayah = 'PHASE83-B')
    into v_a, v_b
    from public.admin_tagihan_per_wilayah('209912');
    if v_a < 1 or v_b <> 0 then
        raise exception
            'SUP-A tagihan scope failed (A rows %, B rows %)', v_a, v_b;
    end if;

    select
        count(*) filter (where wilayah = 'PHASE83-A'),
        count(*) filter (where wilayah = 'PHASE83-B')
    into v_a, v_b
    from public.admin_tagihan_biller_per_wilayah('', '209912');
    if v_a < 1 or v_b <> 0 then
        raise exception
            'SUP-A biller scope failed (A rows %, B rows %)', v_a, v_b;
    end if;

    select
        count(*) filter (where action = 'PHASE83_AUDIT_A'),
        count(*) filter (where action = 'PHASE83_AUDIT_B')
    into v_a, v_b
    from public.admin_list_audit_logs('PHASE83', 10, 0);
    if v_a < 1 or v_b <> 0 then
        raise exception
            'SUP-A audit scope failed (A rows %, B rows %)', v_a, v_b;
    end if;

    select
        count(*) filter (where id_pelanggan like 'P83-A%'),
        count(*) filter (where id_pelanggan like 'P83-B%')
    into v_a, v_b
    from public.search_global_customers('PHASE83', 50, 0);
    if v_a < 2 or v_b <> 0 then
        raise exception
            'SUP-A customer search scope failed (A rows %, B rows %)', v_a, v_b;
    end if;
end $$;

\echo 'PASS: SUP-A positive RPC scope'

-- -----------------------------------------------------------------------------
-- 5. ADMIN-GLOBAL and ADMIN-A — no regression
-- -----------------------------------------------------------------------------
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000003","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_a bigint;
    v_b bigint;
begin
    select
        count(*) filter (where wilayah = 'PHASE83-A'),
        count(*) filter (where wilayah = 'PHASE83-B')
    into v_a, v_b
    from public.admin_tagihan_per_wilayah('209912');
    if v_a < 1 or v_b < 1 then
        raise exception
            'ADMIN-GLOBAL tagihan scope failed (A %, B %)', v_a, v_b;
    end if;

    select
        count(*) filter (where id_pelanggan like 'P83-A%'),
        count(*) filter (where id_pelanggan like 'P83-B%')
    into v_a, v_b
    from public.search_global_customers('PHASE83', 50, 0);
    if v_a < 2 or v_b < 1 then
        raise exception
            'ADMIN-GLOBAL search scope failed (A %, B %)', v_a, v_b;
    end if;

    select
        count(*) filter (where action = 'PHASE83_AUDIT_A'),
        count(*) filter (where action = 'PHASE83_AUDIT_B')
    into v_a, v_b
    from public.admin_list_audit_logs('PHASE83', 10, 0);
    if v_a < 1 or v_b < 1 then
        raise exception
            'ADMIN-GLOBAL audit scope failed (A %, B %)', v_a, v_b;
    end if;
end $$;

reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000004","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_a bigint;
    v_b bigint;
begin
    select
        count(*) filter (where wilayah = 'PHASE83-A'),
        count(*) filter (where wilayah = 'PHASE83-B')
    into v_a, v_b
    from public.admin_tagihan_per_wilayah('209912');
    if v_a < 1 or v_b <> 0 then
        raise exception
            'ADMIN-A tagihan scope failed (A %, B %)', v_a, v_b;
    end if;

    select
        count(*) filter (where id_pelanggan like 'P83-A%'),
        count(*) filter (where id_pelanggan like 'P83-B%')
    into v_a, v_b
    from public.search_global_customers('PHASE83', 50, 0);
    if v_a < 2 or v_b <> 0 then
        raise exception
            'ADMIN-A search scope failed (A %, B %)', v_a, v_b;
    end if;
end $$;

\echo 'PASS: ADMIN-GLOBAL and ADMIN-A RPC scope'

-- -----------------------------------------------------------------------------
-- 6. BILLER-A — self profile, global search, admin RPC denial
-- -----------------------------------------------------------------------------
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"83000000-0000-4000-8000-000000000005","role":"authenticated"}',
    true
);
set local role authenticated;

do $$
declare
    v_a bigint;
    v_b bigint;
    v_denied boolean;
begin
    select
        count(*) filter (where id_pelanggan like 'P83-A%'),
        count(*) filter (where id_pelanggan like 'P83-B%')
    into v_a, v_b
    from public.search_global_customers('PHASE83', 50, 0);
    if v_a < 2 or v_b < 1 then
        raise exception
            'BILLER-A search should remain global (A %, B %)', v_a, v_b;
    end if;

    v_denied := false;
    begin
        perform public.admin_get_operational_counts('209912');
    exception when others then
        v_denied := true;
    end;
    if not v_denied then
        raise exception 'BILLER-A can call admin_get_operational_counts';
    end if;

    v_denied := false;
    begin
        perform * from public.admin_tagihan_per_wilayah('209912');
    exception when others then
        v_denied := true;
    end;
    if not v_denied then
        raise exception 'BILLER-A can call admin_tagihan_per_wilayah';
    end if;

    v_denied := false;
    begin
        perform * from public.admin_tagihan_biller_per_wilayah('', '209912');
    exception when others then
        v_denied := true;
    end;
    if not v_denied then
        raise exception 'BILLER-A can call admin_tagihan_biller_per_wilayah';
    end if;

    v_denied := false;
    begin
        perform * from public.admin_list_audit_logs('', 10, 0);
    exception when others then
        v_denied := true;
    end;
    if not v_denied then
        raise exception 'BILLER-A can call admin_list_audit_logs';
    end if;
end $$;

\echo 'PASS: BILLER-A global search and admin RPC denial'

-- -----------------------------------------------------------------------------
-- 7. Function signatures, volatility, grants, and policy presence
-- -----------------------------------------------------------------------------
reset role;

do $$
declare
    v_count integer;
begin
    select count(*) into v_count
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and p.proname in (
          'admin_get_operational_counts',
          'admin_tagihan_per_wilayah',
          'admin_tagihan_biller_per_wilayah',
          'admin_list_audit_logs',
          'search_global_customers'
      );
    if v_count <> 5 then
        raise exception 'Expected 5 phase 83 RPCs, found %', v_count;
    end if;

    if exists (
        select 1
        from pg_proc p
        join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname in (
              'admin_get_operational_counts',
              'admin_tagihan_per_wilayah',
              'admin_tagihan_biller_per_wilayah',
              'admin_list_audit_logs',
              'search_global_customers'
          )
          and p.prosecdef is not true
    ) then
        raise exception 'One or more phase 83 RPCs are not SECURITY DEFINER';
    end if;

    if (
        select count(*)
        from pg_proc p
        join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname in (
              'admin_get_operational_counts',
              'admin_tagihan_per_wilayah',
              'admin_tagihan_biller_per_wilayah',
              'admin_list_audit_logs',
              'search_global_customers'
          )
          and has_function_privilege('authenticated', p.oid, 'execute')
    ) <> 5 then
        raise exception 'Not all phase 83 RPCs are executable by authenticated';
    end if;

    if exists (
        select 1
        from pg_proc p
        join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname in (
              'admin_get_operational_counts',
              'admin_tagihan_per_wilayah',
              'admin_tagihan_biller_per_wilayah',
              'admin_list_audit_logs',
              'search_global_customers'
          )
          and has_function_privilege('anon', p.oid, 'execute')
    ) then
        raise exception 'A phase 83 RPC is still executable by anon';
    end if;

    if (
        select count(*)
        from pg_proc p
        join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname in (
              'admin_get_operational_counts',
              'admin_tagihan_per_wilayah',
              'admin_tagihan_biller_per_wilayah',
              'admin_list_audit_logs',
              'search_global_customers'
          )
          and (
              (p.proname in (
                  'admin_get_operational_counts',
                  'admin_list_audit_logs',
                  'search_global_customers'
              ) and p.provolatile = 's')
              or
              (p.proname in (
                  'admin_tagihan_per_wilayah',
                  'admin_tagihan_biller_per_wilayah'
              ) and p.provolatile = 'v')
          )
    ) <> 5 then
        raise exception 'Unexpected volatility for a phase 83 RPC';
    end if;

    if not exists (
        select 1
        from pg_policies
        where schemaname = 'public'
          and tablename = 'profiles'
          and policyname = 'profiles_select_self_or_manager'
          and qual like '%current_profile_ulp_id%'
    ) then
        raise exception 'profiles_select_self_or_manager is missing or stale';
    end if;
end $$;

\echo 'PASS: signatures, volatility, ACLs, and profiles policy metadata'
\echo 'PHASE 83 VALIDATION PASSED — rolling back all fixtures'

reset role;
rollback;
