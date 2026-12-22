-- =============================================================================
-- PHASE 83 — SUPERVISOR WITHOUT ULP: CLOSE GLOBAL FALLBACKS
-- =============================================================================
-- STAGING MIGRATION ONLY. Do not run this against production from the
-- backoffice review task. Apply it to staging, run the accompanying test plan,
-- and promote separately after signoff.
--
-- Problem:
--   current_admin_ulp_scope() returns NULL for two different situations:
--     * ADMIN global (intended global access)
--     * SUPERVISOR without a ULP assignment (must have no data)
--
--   policies/RPCs that use `scope IS NULL` as the global branch therefore
--   give an unassigned SUPERVISOR global access.
--
-- Behavior after this migration:
--   * SUPERVISOR with no ULP: profiles SELECT returns only the supervisor's own
--     profile; affected RPCs raise FORBIDDEN_ULP_SCOPE (SQLSTATE 42501).
--   * SUPERVISOR with a ULP: unchanged, scoped to that ULP.
--   * ADMIN global: unchanged.
--   * ADMIN per-ULP: unchanged.
--   * BILLER: unchanged, including the existing global search behavior.
--
-- This migration is read-only with respect to business data. It changes one
-- policy, replaces function bodies without changing signatures, and reasserts
-- authenticated-only execution (PUBLIC/anon execute is revoked on the RPCs).
-- =============================================================================

begin;

-- -----------------------------------------------------------------------------
-- 1. PROFILES SELECT POLICY
-- -----------------------------------------------------------------------------
-- Keep self-read for every role. Split ADMIN and SUPERVISOR branches so a
-- NULL scope can only mean "global" for ADMIN. A supervisor must have a real
-- ULP and the row must be inside it.
--
-- profiles.ulp_id NULL means global ADMIN or unassigned SUPERVISOR, not a
-- legacy Sumedang row. Only BILLER rows may use the legacy mapping; otherwise
-- a Sumedang-scoped manager would incorrectly see the global admin/unassigned
-- supervisor profile.
drop policy if exists profiles_select_self_or_manager on public.profiles;

create policy profiles_select_self_or_manager
on public.profiles
for select
to authenticated
using (
    id = (select auth.uid())
 or (
        (select public.current_profile_role()) = 'ADMIN'
        and (
            (select public.current_admin_ulp_scope()) is null
            or coalesce(
                   ulp_id,
                   case
                       when role::text = 'BILLER'
                       then (select public.ulp_legacy_id())
                   end
               ) = (select public.current_admin_ulp_scope())
        )
    )
 or (
        (select public.current_profile_role()) = 'SUPERVISOR'
        and (select public.current_profile_ulp_id()) is not null
        and coalesce(
                ulp_id,
                case
                    when role::text = 'BILLER'
                    then (select public.ulp_legacy_id())
                end
            ) = (select public.current_profile_ulp_id())
    )
);

-- -----------------------------------------------------------------------------
-- 2. ADMIN OPERATIONAL COUNTS
-- -----------------------------------------------------------------------------
create or replace function public.admin_get_operational_counts(p_period text default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_period text := nullif(btrim(coalesce(p_period, '')), '');
    v_role   text;
    v_scope  text;
    v_result jsonb;
begin
    v_role := public.admin_assert_access(true);
    v_scope := public.current_admin_ulp_scope();

    if v_role = 'SUPERVISOR' and v_scope is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    if v_period is null then
        select max(period) into v_period
        from public.billings
        where period ~ '^[0-9]{6}$';
    end if;

    select jsonb_build_object(
        'period', v_period,
        'customers_total', (select count(*) from public.customers c
                            where v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope),
        'customers_active', (select count(*) from public.customers c
                             where (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
                               and upper(c.status) = 'ACTIVE'),
        'billings_total', (select count(*) from public.billings b
                           where v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope),
        'billings_period', (select count(*) from public.billings b
                            where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
                              and b.period = v_period),
        'paid_period', (select count(*) from public.billings b
                        where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
                          and b.period = v_period and b.status = 'PAID'),
        'unpaid_period', (select count(*) from public.billings b
                          where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
                            and b.period = v_period and b.status <> 'PAID'),
        'rptag_period', (select coalesce(sum(b.amount), 0) from public.billings b
                         where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
                           and b.period = v_period),
        'unpaid_rptag_period', (select coalesce(sum(b.amount), 0) from public.billings b
                                where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
                                  and b.period = v_period and b.status <> 'PAID'),
        'billers_active', (select count(*) from public.profiles p
                           where p.role = 'BILLER' and p.active = true
                             and (v_scope is null or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_scope)),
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
              and (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
              and not exists (
                  select 1 from public.billings b
                  where b.customer_id = c.id and b.period = s.period
              )
        ),
        'last_inquiry_at', (select max(l.last_queried_at) from public.pitu_inquiry_audit l
                            where v_scope is null
                               or (v_scope = '13db0839-386a-4b4c-9429-f442bbc26208' and l.biller_id like '53517.%')
                               or (v_scope is distinct from '13db0839-386a-4b4c-9429-f442bbc26208' and l.biller_id not like '53517.%')),
        'last_sync_at', (select max(completed_at) from public.sync_jobs where upper(status) in ('COMPLETED', 'COMPLETED_WITH_ERRORS')),
        'last_billing_update_at', (select max(b.updated_at) from public.billings b
                                   where v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope),
        'last_health_capture_at', (select max(captured_at) from public.system_health_snapshots),
        'generated_at', now()
    ) into v_result;

    return v_result;
end;
$$;

revoke all on function public.admin_get_operational_counts(text) from public, anon;
grant execute on function public.admin_get_operational_counts(text) to authenticated;

-- -----------------------------------------------------------------------------
-- 3. TAGIHAN PER WILAYAH
-- -----------------------------------------------------------------------------
create or replace function public.admin_tagihan_per_wilayah(p_period text default null)
returns table(wilayah text, region_code text, customer_count bigint, billing_count bigint, paid_count bigint, unpaid_count bigint, total_amount numeric, paid_amount numeric, unpaid_amount numeric, biller_count bigint, period_used text)
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_role public.user_role;
    v_scope text := public.current_admin_ulp_scope();
    v_region text;
    v_period text;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    select p.role, p.region_id into v_role, v_region
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1;
    if v_role is null then
        raise exception 'FORBIDDEN_INACTIVE_OR_UNKNOWN';
    end if;
    if v_role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'FORBIDDEN_ADMIN_ONLY';
    end if;
    if v_role = 'SUPERVISOR'::public.user_role and v_scope is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    v_period := nullif(btrim(coalesce(p_period, '')), '');
    if v_period is null then
        select max(b.period) into v_period from public.billings b;
    end if;

    return query
    with wilayah_map as (
        select r.id::text as region_id,
               r.code       as region_code,
               r.name::text as wilayah
        from public.regions r
    ),
    customer_wilayah as (
        -- jalur 1: wilayah master eksplisit (master Tanjung Sari)
        select c.id as customer_id,
               c.biller_id,
               nullif(btrim(c.wilayah), '') as wilayah
        from public.customers c
        where nullif(btrim(c.wilayah), '') is not null
          and (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
        union all
        -- jalur 2: prefix rbm_code -> regions (perilaku lama; hanya baris TANPA wilayah master)
        select c.id as customer_id,
               c.biller_id,
               wm.wilayah
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
        where nullif(btrim(c.wilayah), '') is null
          and (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
    ),
    wilayah_agg as (
        select cw.wilayah,
               count(distinct cw.customer_id)                               as customer_count,
               count(b.id)                                                  as billing_count,
               count(b.id) filter (where b.status = 'PAID')                 as paid_count,
               count(b.id) filter (where b.status <> 'PAID')                as unpaid_count,
               coalesce(sum(b.amount), 0)                                   as total_amount,
               coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0)  as paid_amount,
               coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0) as unpaid_amount,
               count(distinct cw.biller_id)                                 as biller_count
        from customer_wilayah cw
        left join public.billings b
               on b.customer_id = cw.customer_id
              and v_period is not null
              and b.period = v_period
        group by cw.wilayah
    ),
    wilayah_names as (
        -- hanya wilayah yang punya pelanggan dalam scope; region_code diambil dari regions bila ada
        select x.wilayah, max(x.region_code) as region_code
        from (
            select wm.wilayah, wm.region_code
            from wilayah_map wm
            join customer_wilayah cw on cw.wilayah = wm.wilayah
            union all
            select cw.wilayah, ''::text as region_code
            from customer_wilayah cw
        ) x
        group by x.wilayah
    )
    select n.wilayah, n.region_code, a.customer_count, a.billing_count, a.paid_count, a.unpaid_count,
           a.total_amount, a.paid_amount, a.unpaid_amount, a.biller_count, coalesce(v_period, '')
    from wilayah_names n
    join wilayah_agg a on a.wilayah = n.wilayah
    order by n.wilayah;
end;
$$;

revoke all on function public.admin_tagihan_per_wilayah(text) from public, anon;
grant execute on function public.admin_tagihan_per_wilayah(text) to authenticated;

-- -----------------------------------------------------------------------------
-- 4. TAGIHAN BILLER PER WILAYAH
-- -----------------------------------------------------------------------------
create or replace function public.admin_tagihan_biller_per_wilayah(p_wilayah text, p_period text default null)
returns table(wilayah text, biller_id text, biller_name text, customer_count bigint, billing_count bigint, paid_count bigint, unpaid_count bigint, total_amount numeric, unpaid_amount numeric, period_used text)
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_role public.user_role;
    v_scope text := public.current_admin_ulp_scope();
    v_period text;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    select p.role into v_role
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1;
    if v_role is null then
        raise exception 'FORBIDDEN_INACTIVE_OR_UNKNOWN';
    end if;
    if v_role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'FORBIDDEN_ADMIN_ONLY';
    end if;
    if v_role = 'SUPERVISOR'::public.user_role and v_scope is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    v_period := nullif(btrim(coalesce(p_period, '')), '');
    if v_period is null then
        select max(b.period) into v_period from public.billings b;
    end if;

    return query
    with wilayah_map as (
        select r.id::text as region_id,
               r.code       as region_code,
               r.name::text as wilayah
        from public.regions r
    ),
    customer_wilayah as (
        select c.id as customer_id, c.biller_id, nullif(btrim(c.wilayah), '') as wilayah
        from public.customers c
        where nullif(btrim(c.wilayah), '') is not null
          and (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
        union all
        select c.id as customer_id, c.biller_id, wm.wilayah
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
        where nullif(btrim(c.wilayah), '') is null
          and (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
    ),
    scoped as (
        select cw.customer_id, cw.biller_id, cw.wilayah
        from customer_wilayah cw
        where btrim(coalesce(p_wilayah, '')) = ''
           or lower(cw.wilayah) = lower(btrim(p_wilayah))
    )
    select
        s.wilayah,
        s.biller_id::text,
        coalesce(bl.name, s.biller_id::text)                             as biller_name,
        count(distinct s.customer_id)                                    as customer_count,
        count(b.id)                                                      as billing_count,
        count(b.id) filter (where b.status = 'PAID')                     as paid_count,
        count(b.id) filter (where b.status <> 'PAID')                    as unpaid_count,
        coalesce(sum(b.amount), 0)                                       as total_amount,
        coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0)     as unpaid_amount,
        coalesce(v_period, '')                                           as period_used
    from scoped s
    left join public.billings b
           on b.customer_id = s.customer_id
          and v_period is not null
          and b.period = v_period
    left join public.billers bl on bl.username = s.biller_id
    group by s.wilayah, s.biller_id, bl.name
    order by count(b.id) desc, s.biller_id;
end;
$$;

revoke all on function public.admin_tagihan_biller_per_wilayah(text, text) from public, anon;
grant execute on function public.admin_tagihan_biller_per_wilayah(text, text) to authenticated;

-- -----------------------------------------------------------------------------
-- 5. AUDIT LOG LIST
-- -----------------------------------------------------------------------------
create or replace function public.admin_list_audit_logs(p_search text default '', p_limit integer default 100, p_offset integer default 0)
returns table(id text, action text, module text, actor_id uuid, actor_name text, actor_role text, entity text, entity_id text, details text, result text, created_at timestamp with time zone)
language plpgsql
stable
security definer
set search_path = public
as $$
declare
    v_uid   uuid := auth.uid();
    v_role  text;
    v_scope text := public.current_admin_ulp_scope();
    v_q     text := btrim(coalesce(p_search, ''));
    v_lim   integer := least(greatest(coalesce(p_limit, 100), 1), 200);
    v_off   integer := greatest(coalesce(p_offset, 0), 0);
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    select upper(coalesce(p.role::text, '')) into v_role
    from public.profiles p
    where p.id = v_uid and p.active = true
    limit 1;

    if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR', 'SUPER_ADMIN') then
        raise exception 'FORBIDDEN_NOT_ADMIN';
    end if;
    if v_role = 'SUPERVISOR' and v_scope is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    return query
    select
        l.id::text,
        l.action,
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'module' else null end, ''), ''),
        l.user_id,
        pf.full_name,
        pf.role::text,
        l.entity,
        l.entity_id,
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'note' else null end, ''), l.details),
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'result' else null end, ''), 'OK'),
        l.created_at
    from public.audit_logs l
    left join public.profiles pf on pf.id = l.user_id
    where (v_scope is null or coalesce(l.ulp_id, public.ulp_legacy_id()) = v_scope)
      and (v_q = ''
        or l.action ilike '%' || v_q || '%'
        or coalesce(l.entity, '') ilike '%' || v_q || '%'
        or coalesce(l.entity_id, '') ilike '%' || v_q || '%'
        or coalesce(l.details, '') ilike '%' || v_q || '%'
        or coalesce(pf.full_name, '') ilike '%' || v_q || '%')
    order by l.created_at desc, l.id desc
    limit v_lim
    offset v_off;
end;
$$;

revoke all on function public.admin_list_audit_logs(text, integer, integer) from public, anon;
grant execute on function public.admin_list_audit_logs(text, integer, integer) to authenticated;

-- -----------------------------------------------------------------------------
-- 6. GLOBAL CUSTOMER SEARCH
-- -----------------------------------------------------------------------------
-- BILLER keeps its existing global-search behavior. The SUPERVISOR branch must
-- not inherit the global branch through a NULL scope.
create or replace function public.search_global_customers(p_query text default '', p_limit integer default 50, p_offset integer default 0)
returns table(server_id uuid, id_pelanggan text, nama text, alamat text, tarif text, daya integer, no_hp text, status text, biller_id text, biller_name text, category text, bill_amount bigint, admin_bank_amount bigint, penalty_amount bigint, invoice_total bigint, bill_period text, due_date date, is_paid boolean, latitude double precision, longitude double precision, rbm_code text, gardu text, tiang text)
language plpgsql
stable
security definer
set search_path to 'public'
as $$
declare
  v_role public.user_role;
  v_scope text := public.current_admin_ulp_scope();
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  select role into v_role from public.profiles where id = auth.uid();
  if v_role is null then
    raise exception 'Profile not found';
  end if;
  if v_role = 'SUPERVISOR'::public.user_role and v_scope is null then
    raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
  end if;
  if p_limit < 1 or p_limit > 200 then
    raise exception 'Invalid page size';
  end if;
  if nullif(trim(coalesce(p_query, '')), '') is null then
    raise exception 'Search keyword required';
  end if;

  return query
  with assignment as (
    select distinct on (s.idpel)
      s.idpel, s.username as username, s.kode_petugas as kode_petugas, s.rbm as rbm, s.gardu, s.tiang, s.name as name
    from public.customer_import_staging_v2 s
    order by s.idpel, s.id desc
  ),
  latest_bill as (
    select distinct on (b.customer_id)
      b.customer_id, b.period, b.amount, b.admin_bank, b.penalty,
      b.total_amount, b.status, b.category, b.due_date, b.biller_id, b.rbm_code
    from public.billings b
    order by b.customer_id, b.period desc, b.updated_at desc
  )
  select
    c.id,
    c.id_pelanggan,
    c.nama,
    c.alamat,
    c.tarif,
    c.daya,
    c.no_hp,
    c.status,
    coalesce(lb.biller_id, p.biller_id, a.username, a.kode_petugas),
    coalesce(pm.full_name, p.full_name, a.name),
    coalesce(lb.category, 'PREVENTIF'),
    case
      when coalesce(lb.amount, 0)::bigint > 0 then lb.amount::bigint
      else greatest(coalesce(lb.total_amount, 0)::bigint
                    - coalesce(lb.admin_bank, 0)::bigint
                    - coalesce(lb.penalty, 0)::bigint, 0)
    end,
    coalesce(lb.admin_bank, 0)::bigint,
    coalesce(lb.penalty, 0)::bigint,
    coalesce(lb.total_amount, 0)::bigint,
    lb.period,
    lb.due_date,
    coalesce(lb.status = 'PAID', false),
    case when c.koordinat is not null then extensions.st_y(c.koordinat::extensions.geometry) end,
    case when c.koordinat is not null then extensions.st_x(c.koordinat::extensions.geometry) end,
    coalesce(lb.rbm_code, a.rbm),
    a.gardu,
    a.tiang
  from public.customers c
  left join assignment a on a.idpel = c.id_pelanggan
  left join latest_bill lb on lb.customer_id = c.id
  left join public.profiles p on p.biller_id = coalesce(lb.biller_id, a.username, a.kode_petugas)
  left join public.profiles pm on pm.biller_id = lb.biller_id
  where (v_role::text = 'BILLER'
         or v_scope is null
         or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
    and not exists (
    select 1
    from regexp_split_to_table(lower(trim(coalesce(p_query, ''))), '[[:space:],/]+') as tok
    where tok <> ''
      and not (
           c.id_pelanggan ilike '%' || tok || '%'
        or c.nama ilike '%' || tok || '%'
        or c.alamat ilike '%' || tok || '%'
        or coalesce(c.tarif, '') ilike '%' || tok || '%'
        or c.daya::text = tok
        or coalesce(a.rbm, '') ilike '%' || tok || '%'
        or coalesce(a.gardu, '') ilike '%' || tok || '%'
        or coalesce(a.tiang, '') ilike '%' || tok || '%'
        or coalesce(pm.full_name, p.full_name, a.name, '') ilike '%' || tok || '%'
      )
  )
  order by c.nama, c.id_pelanggan
  limit p_limit offset greatest(p_offset, 0);
end;
$$;

revoke all on function public.search_global_customers(text, integer, integer) from public, anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;

-- Make the changed function/policy visible to PostgREST after commit.
notify pgrst, 'reload schema';

commit;
