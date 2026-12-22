-- =============================================================================
-- PHASE 81 — ADMIN PER-ULP: ISOLASI DATA ADMIN SUMEDANG KOTA (53511) & TANJUNG SARI (53517)
-- =============================================================================
-- KONTEKS:
--   Dua akun ADMIN per-ULP dibuat/di-set (lihat /root/phase81_admin_setup.sh di VPS):
--     * rahmatkardiat@gmail.com  -> ADMIN, ulp_id = SUMEDANG-KOTA (c7c2bd75-...)
--     * o85221712490@gmail.com   -> ADMIN, ulp_id = TANJUNG-SARI  (13db0839-...)
--   adminbmax@bmax.local tetap ADMIN GLOBAL (ulp_id NULL -> lihat semua ULP).
--
-- PRINSIP:
--   * Role BILLER TIDAK DIUBAH SAMA SEKALI (policy BILLER & jalur inquiry/worker tetap).
--   * ADMIN dengan ulp_id terisi -> data di-scope ke ULP-nya; ADMIN tanpa ulp_id -> global
--     (kompatibel dgn akun operasional eksisting).
--   * Baris legacy (ulp_id NULL, era sebelum tagging) diasumsikan milik ULP DEFAULT
--     (SUMEDANG-KOTA) sampai backfill ulp_id lama dijalankan (keputusan: ditunda).
--   * pitu_inquiry_audit TIDAK punya kolom ulp_id; pemisahan lewat prefix biller_id:
--       '53517.%' = Tanjung Sari, selain itu = Sumedang Kota (2 ULP saat ini).
--   * RPC SECURITY DEFINER di-scope di dalam badan fungsi (RLS tidak berlaku di dalamnya).
--   * Engine/worker inquiry tidak disentuh (mereka pakai service_role, bypass RLS).
--
-- REVERSIBEL: seksi ROLLBACK di bawah (restore policy & fungsi lama; ulp_id dari tabel
-- backup _bak_phase81_*; akun Andri dihapus bila perlu).
-- =============================================================================

\set ON_ERROR_STOP on

begin;

-- -----------------------------------------------------------------------------
-- 1. HELPER BARU (SECURITY DEFINER, pola sama dgn helper current_profile_*)
-- -----------------------------------------------------------------------------
create or replace function public.ulp_legacy_id()
returns text
language sql
stable
security definer
set search_path to ''
as $$
    select u.id::text from public.ulps u where u.code = 'SUMEDANG-KOTA' limit 1
$$;

create or replace function public.current_admin_ulp_scope()
returns text
language sql
stable
security definer
set search_path to ''
as $$
    select p.ulp_id from public.profiles p
    where p.id = (select auth.uid())
      and coalesce(p.active, true) = true
      and p.role::text in ('ADMIN', 'SUPERVISOR')
    limit 1
$$;

revoke all on function public.ulp_legacy_id() from public, anon;
grant execute on function public.ulp_legacy_id() to authenticated;
revoke all on function public.current_admin_ulp_scope() from public, anon;
grant execute on function public.current_admin_ulp_scope() to authenticated;

-- -----------------------------------------------------------------------------
-- 2. BACKUP BARIS YANG AKAN DIUBAH (untuk rollback ulp_id)
-- -----------------------------------------------------------------------------
drop table if exists public._bak_phase81_profiles;
create table public._bak_phase81_profiles as
    select id, email, username, ulp_id, role, active, updated_at from public.profiles;

drop table if exists public._bak_phase81_billers;
create table public._bak_phase81_billers as
    select id, code, username, ulp_id, active from public.billers;

revoke all on public._bak_phase81_profiles from anon, authenticated;
revoke all on public._bak_phase81_billers from anon, authenticated;

-- -----------------------------------------------------------------------------
-- 3. BACKFILL MAPPING ULP (dari prefix username — otoritas mapping hasil import §21)
--    53517.* -> TANJUNG-SARI ; 53511.* -> SUMEDANG-KOTA ; lainnya dibiarkan NULL (legacy)
-- -----------------------------------------------------------------------------
update public.profiles
set ulp_id = '13db0839-386a-4b4c-9429-f442bbc26208'
where username like '53517.%' and ulp_id is null;

update public.profiles
set ulp_id = 'c7c2bd75-43e7-418b-b999-2ef873883def'
where username like '53511.%' and ulp_id is null;

update public.billers
set ulp_id = '13db0839-386a-4b4c-9429-f442bbc26208'::uuid
where username like '53517.%' and ulp_id is null;

update public.billers
set ulp_id = 'c7c2bd75-43e7-418b-b999-2ef873883def'::uuid
where username like '53511.%' and ulp_id is null;

-- -----------------------------------------------------------------------------
-- 4. RLS — POLICY BARU (drop + create)
--    Pola: ADMIN scoped = coalesce(ulp_id, legacy) = scope ; ADMIN global (scope NULL) = semua.
--    SUPERVISOR ikut pola sama (tidak ada profile SUPERVISOR saat ini — zero impact).
--    Cabang BILLER TIDAK DIUBAH.
-- -----------------------------------------------------------------------------

-- 4a. BILLINGS
drop policy if exists billings_select_scoped on public.billings;
create policy billings_select_scoped on public.billings
for select to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
 or ((select current_profile_role()) = 'BILLER'
      and (lower(trim(both from biller_id)) = lower(trim(both from (select current_profile_biller_id()))))
      and (not is_shared_supervisor_rbm(rbm_code)))
);

drop policy if exists billings_manager_update on public.billings;
create policy billings_manager_update on public.billings
for update to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id())))
with check (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
);

drop policy if exists billings_manager_insert on public.billings;
create policy billings_manager_insert on public.billings
for insert to authenticated
with check (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
);

drop policy if exists billings_admin_delete on public.billings;
create policy billings_admin_delete on public.billings
for delete to authenticated
using (
    (select current_profile_role()) = 'ADMIN'
    and ((select current_admin_ulp_scope()) is null
         or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope()))
);

-- 4b. CUSTOMERS
drop policy if exists customers_select_scoped on public.customers;
create policy customers_select_scoped on public.customers
for select to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
 or ((select current_profile_role()) = 'BILLER'
      and (lower(trim(both from biller_id)) = lower(trim(both from (select current_profile_biller_id()))))
      and (not is_shared_supervisor_rbm(rbm_code)))
);

drop policy if exists customers_manager_update on public.customers;
create policy customers_manager_update on public.customers
for update to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id())))
with check (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
);

drop policy if exists customers_manager_insert on public.customers;
create policy customers_manager_insert on public.customers
for insert to authenticated
with check (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
);

drop policy if exists customers_admin_delete on public.customers;
create policy customers_admin_delete on public.customers
for delete to authenticated
using (
    (select current_profile_role()) = 'ADMIN'
    and ((select current_admin_ulp_scope()) is null
         or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope()))
);

-- 4c. PAYMENTS (tabel saat ini kosong; policy disamakan demi konsistensi)
drop policy if exists payments_select_scoped on public.payments;
create policy payments_select_scoped on public.payments
for select to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
 or ((select current_profile_role()) = 'BILLER'
      and (lower(trim(both from biller_id)) = lower(trim(both from (select current_profile_biller_id())))))
);

-- 4d. PITU_INQUIRY_AUDIT — ADMIN scoped lewat prefix biller_id ('53517.' = Tanjung Sari;
--     selain itu = Sumedang Kota). Tabel tidak punya kolom ulp_id.
drop policy if exists pitu_inquiry_audit_select_scoped on public.pitu_inquiry_audit;
create policy pitu_inquiry_audit_select_scoped on public.pitu_inquiry_audit
for select to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and (
           (select current_admin_ulp_scope()) is null
        or (    (select current_admin_ulp_scope()) = '13db0839-386a-4b4c-9429-f442bbc26208'
            and biller_id like '53517.%')
        or (    (select current_admin_ulp_scope()) is distinct from '13db0839-386a-4b4c-9429-f442bbc26208'
            and biller_id not like '53517.%')
      ))
 or ((select current_profile_role()) = 'BILLER'
      and (lower(trim(both from biller_id)) = lower(trim(both from (select current_profile_biller_id())))))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and biller_id in (
          select b.username from public.billers b
          where coalesce(b.ulp_id::text, (select public.ulp_legacy_id())) = (select current_profile_ulp_id())
      ))
);

-- 4e. BILLERS
drop policy if exists billers_select_scoped on public.billers;
create policy billers_select_scoped on public.billers
for select to authenticated
using (
    ((select current_profile_role()) = 'ADMIN'
      and ((select current_admin_ulp_scope()) is null
           or coalesce(ulp_id::text, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
 or ((select current_profile_role()) = 'SUPERVISOR'
      and coalesce(ulp_id::text, (select public.ulp_legacy_id())) = (select current_profile_ulp_id()))
 or ((select current_profile_role()) = 'BILLER'
      and (lower(trim(both from username)) = lower(trim(both from (select current_profile_biller_id())))))
);

-- 4f. PROFILES — lihat diri sendiri + (untuk admin/supervisor) profile dalam scope ULP-nya
drop policy if exists profiles_select_self_or_manager on public.profiles;
create policy profiles_select_self_or_manager on public.profiles
for select to authenticated
using (
    (id = (select uid()))
 or (    (select current_profile_role()) in ('ADMIN', 'SUPERVISOR')
     and ((select current_admin_ulp_scope()) is null
          or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope())))
);

drop policy if exists profiles_admin_update on public.profiles;
create policy profiles_admin_update on public.profiles
for update to authenticated
using (
    (select current_profile_role()) = 'ADMIN'
    and ((select current_admin_ulp_scope()) is null
         or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope()))
)
with check (
    (select current_profile_role()) = 'ADMIN'
    and ((select current_admin_ulp_scope()) is null
         or coalesce(ulp_id, (select public.ulp_legacy_id())) = (select current_admin_ulp_scope()))
);

-- -----------------------------------------------------------------------------
-- 5. RPC SECURITY DEFINER — PATCH SCOPE PER-ULP (signature TIDAK berubah)
-- -----------------------------------------------------------------------------

-- 5a. admin_get_operational_counts -------------------------------------------------
create or replace function public.admin_get_operational_counts(p_period text default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_period text := nullif(btrim(coalesce(p_period, '')), '');
    v_scope  text := public.current_admin_ulp_scope();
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
end $$;

revoke all on function public.admin_get_operational_counts(text) from public, anon;
grant execute on function public.admin_get_operational_counts(text) to authenticated;

-- 5b. admin_list_billings ----------------------------------------------------------
create or replace function public.admin_list_billings(p_search text default '', p_period text default '', p_limit integer default 50, p_offset integer default 0)
returns table(id text, customer_id text, id_pelanggan text, nama text, period text, amount numeric, admin_bank numeric, total_amount numeric, status text, category text, due_date text, biller_id text, ulp_id text, rbm_code text)
language plpgsql
security definer
set search_path to ''
as $$
declare v_role text;
declare v_scope text := public.current_admin_ulp_scope();
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  select p.role::text into v_role
  from public.profiles p
  where p.id=auth.uid() and p.active=true limit 1;
  if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;

  return query
  select
    b.id::text,
    b.customer_id::text,
    c.id_pelanggan,
    c.nama,
    b.period,
    b.amount,
    b.admin_bank,
    (b.total_amount + coalesce(b.penalty,0)) as total_amount,
    b.status,
    b.category,
    b.due_date::text,
    b.biller_id,
    b.ulp_id,
    b.rbm_code
  from public.billings b
  join public.customers c on c.id=b.customer_id
  where (v_scope is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope)
    and (p_period is null or btrim(p_period)='' or b.period ilike '%'||btrim(p_period)||'%')
    and (
      p_search is null or btrim(p_search)=''
      or c.id_pelanggan ilike '%'||btrim(p_search)||'%'
      or c.nama ilike '%'||btrim(p_search)||'%'
      or coalesce(b.biller_id,'') ilike '%'||btrim(p_search)||'%'
      or coalesce(b.status,'') ilike '%'||btrim(p_search)||'%'
      or coalesce(b.category,'') ilike '%'||btrim(p_search)||'%'
    )
  order by b.period desc,c.nama
  limit greatest(1,least(p_limit,100)) offset greatest(p_offset,0);
end;
$$;

revoke all on function public.admin_list_billings(text, text, integer, integer) from public, anon;
grant execute on function public.admin_list_billings(text, text, integer, integer) to authenticated;

-- 5c. admin_list_customers ---------------------------------------------------------
create or replace function public.admin_list_customers(p_search text default '', p_limit integer default 50, p_offset integer default 0, p_period text default '', p_pay_status text default '', p_category text default '')
returns table(id text, id_pelanggan text, nama text, alamat text, tarif text, daya integer, no_hp text, status text, biller_id text, ulp_id text, rbm_code text, bill_period text, bill_category text, bill_pay_status text, bill_rptag numeric, bill_admin_bank numeric, bill_penalty numeric, bill_invoice_total numeric)
language plpgsql
security definer
set search_path to ''
as $$
declare
    v_role  text;
    v_scope text := public.current_admin_ulp_scope();
    v_period text;
    v_pay   text;
    v_cat   text;
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role
    from public.profiles p
    where p.id = auth.uid() and p.active = true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;

    v_period := nullif(btrim(coalesce(p_period, '')), '');
    if v_period is null then
        select max(b.period) into v_period from public.billings b;
    end if;
    v_pay := nullif(btrim(coalesce(p_pay_status, '')), '');
    v_cat := nullif(btrim(coalesce(p_category, '')), '');

    return query
    with billing_prev as (
        select b.customer_id, b.status as prev_status, b.penalty as prev_penalty, b.id as prev_id
        from public.billings b
        where b.period = to_char((to_date(v_period, 'YYYYMM') - interval '1 month'), 'YYYYMM')
    )
    select
        c.id::text, c.id_pelanggan, c.nama, c.alamat, c.tarif, c.daya, c.no_hp,
        c.status::text, c.biller_id, c.ulp_id, c.rbm_code,
        case
            when bc.id is not null
                 and upper(coalesce(bc.category,'')) = 'IRISAN'
                 and upper(coalesce(bc.status,''))   = 'UNPAID'
                 and upper(coalesce(bp.prev_status,'')) = 'UNPAID'
            then to_char((to_date(v_period,'YYYYMM') - interval '1 month'), 'YYYYMM') || ',' || v_period
            else v_period
        end                                                              as bill_period,
        bc.category::text                                                as bill_category,
        bc.status::text                                                  as bill_pay_status,
        case
            when bc.id is null then null::numeric
            when upper(coalesce(bc.category,'')) = 'IRISAN'
                 and upper(coalesce(bc.status,'')) = 'UNPAID'
                 and upper(coalesce(bp.prev_status,'')) = 'UNPAID'
            then bc.total_amount
            else bc.amount
        end                                                              as bill_rptag,
        bc.admin_bank                                                    as bill_admin_bank,
        case
            when bc.id is null then null::numeric
            when upper(coalesce(bc.category,'')) = 'IRISAN'
                 and upper(coalesce(bc.status,'')) = 'UNPAID'
                 and upper(coalesce(bp.prev_status,'')) = 'UNPAID'
            then coalesce(bp.prev_penalty, 0)
            else coalesce(bc.penalty, 0)
        end                                                              as bill_penalty,
        case
            when bc.id is null then null::numeric
            when upper(coalesce(bc.category,'')) = 'IRISAN'
                 and upper(coalesce(bc.status,'')) = 'UNPAID'
                 and upper(coalesce(bp.prev_status,'')) = 'UNPAID'
            then coalesce(bc.total_amount, 0) + coalesce(bp.prev_penalty, 0)
            else coalesce(bc.total_amount, 0)
        end                                                              as bill_invoice_total
    from public.customers c
    left join lateral (
        select b.*
        from public.billings b
        where b.customer_id = c.id and b.period = v_period
        order by b.id
        limit 1
    ) bc on true
    left join lateral (
        select p.prev_status, p.prev_penalty
        from billing_prev p
        where p.customer_id = c.id
        order by (case when upper(coalesce(p.prev_status,''))='UNPAID' then 0 else 1 end),
                 p.prev_penalty desc nulls last, p.prev_id
        limit 1
    ) bp on true
    where (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
      and (p_search is null or btrim(p_search) = ''
           or c.id_pelanggan ilike '%' || btrim(p_search) || '%'
           or c.nama        ilike '%' || btrim(p_search) || '%'
           or coalesce(c.biller_id,'') ilike '%' || btrim(p_search) || '%'
           or coalesce(c.ulp_id,'')     ilike '%' || btrim(p_search) || '%'
           or coalesce(c.rbm_code,'')   ilike '%' || btrim(p_search) || '%')
      and (v_pay is null or (bc.id is not null and upper(coalesce(bc.status,'')) = upper(v_pay)))
      and (v_cat is null or (bc.id is not null and upper(coalesce(bc.category,'')) = upper(v_cat)))
    order by c.nama, c.id_pelanggan
    limit greatest(1, least(p_limit, 100)) offset greatest(p_offset, 0);
end;
$$;

revoke all on function public.admin_list_customers(text, integer, integer, text, text, text) from public, anon;
grant execute on function public.admin_list_customers(text, integer, integer, text, text, text) to authenticated;

-- 5d. admin_list_users -------------------------------------------------------------
create or replace function public.admin_list_users(p_search text default '', p_limit integer default 50, p_offset integer default 0)
returns table(id text, email text, full_name text, role text, active boolean, biller_id text, username text, kode_petugas text, ulp_id text, region_id text)
language plpgsql
security definer
set search_path to ''
as $$
declare v_role text;
declare v_scope text := public.current_admin_ulp_scope();
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role from public.profiles p where p.id = auth.uid() and p.active = true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;
    return query
    select p.id::text, p.email, p.full_name, p.role::text, p.active, p.biller_id, p.username,
           p.kode_petugas, p.ulp_id, p.region_id
    from public.profiles p
    where (v_scope is null
           or p.id = auth.uid()
           or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_scope)
      and (p_search is null or btrim(p_search) = ''
         or coalesce(p.email,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.full_name,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.biller_id,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.username,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.kode_petugas,'') ilike '%' || btrim(p_search) || '%')
    order by p.role::text, p.full_name, p.email
    limit greatest(1, least(p_limit, 100)) offset greatest(p_offset, 0);
end;
$$;

revoke all on function public.admin_list_users(text, integer, integer) from public, anon;
grant execute on function public.admin_list_users(text, integer, integer) to authenticated;

-- 5e. admin_list_billers -----------------------------------------------------------
create or replace function public.admin_list_billers(p_search text default '', p_limit integer default 50, p_offset integer default 0)
returns table(profile_id text, biller_code text, biller_id text, username text, full_name text, email text, role text, profile_active boolean, biller_active boolean, region_id text, ulp_id text, kode_petugas text)
language plpgsql
security definer
set search_path to ''
as $$
declare v_role text;
declare v_scope text := public.current_admin_ulp_scope();
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role from public.profiles p where p.id = auth.uid() and p.active = true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;

    return query
    select
        coalesce(p.id::text, ''),
        b.code,
        coalesce(p.biller_id, b.username),
        coalesce(p.username, b.username),
        coalesce(p.full_name, b.name),
        p.email,
        coalesce(p.role::text, 'BILLER'),
        coalesce(p.active, false),
        coalesce(b.active, false),
        p.region_id,
        coalesce(p.ulp_id, b.ulp_id::text),
        p.kode_petugas
    from public.billers b
    left join lateral (
        select pp.*
        from public.profiles pp
        where pp.role = 'BILLER'
          and (pp.biller_id = b.username or pp.biller_id = b.code or pp.username = b.username)
        order by pp.active desc, pp.updated_at desc nulls last
        limit 1
    ) p on true
    where (v_scope is null or coalesce(b.ulp_id::text, public.ulp_legacy_id()) = v_scope)
      and (p_search is null or btrim(p_search) = ''
         or b.code ilike '%' || btrim(p_search) || '%'
         or b.name ilike '%' || btrim(p_search) || '%'
         or b.username ilike '%' || btrim(p_search) || '%'
         or coalesce(p.full_name,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.email,'') ilike '%' || btrim(p_search) || '%'
         or coalesce(p.kode_petugas,'') ilike '%' || btrim(p_search) || '%')
    order by coalesce(p.full_name, b.name), b.code
    limit greatest(1, least(p_limit, 100)) offset greatest(p_offset, 0);
end;
$$;

revoke all on function public.admin_list_billers(text, integer, integer) from public, anon;
grant execute on function public.admin_list_billers(text, integer, integer) to authenticated;

-- 5f. admin_tagihan_per_wilayah ----------------------------------------------------
create or replace function public.admin_tagihan_per_wilayah(p_period text default null)
returns table(wilayah text, region_code text, customer_count bigint, billing_count bigint, paid_count bigint, unpaid_count bigint, total_amount numeric, paid_amount numeric, unpaid_amount numeric, biller_count bigint, period_used text)
language plpgsql
security definer
set search_path to ''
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
        select c.id as customer_id,
               c.biller_id,
               wm.wilayah,
               wm.region_code
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
        where v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope
    )
    select
        wm.wilayah,
        wm.region_code,
        count(distinct cw.customer_id)                                    as customer_count,
        count(b.id)                                                       as billing_count,
        count(b.id) filter (where b.status = 'PAID')                      as paid_count,
        count(b.id) filter (where b.status <> 'PAID')                     as unpaid_count,
        coalesce(sum(b.amount), 0)                                        as total_amount,
        coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0)       as paid_amount,
        coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0)      as unpaid_amount,
        count(distinct cw.biller_id)                                      as biller_count,
        coalesce(v_period, '')                                            as period_used
    from wilayah_map wm
    left join customer_wilayah cw on cw.wilayah = wm.wilayah
    left join public.billings b
           on b.customer_id = cw.customer_id
          and v_period is not null
          and b.period = v_period
    group by wm.wilayah, wm.region_code
    order by wm.wilayah;
end;
$$;

revoke all on function public.admin_tagihan_per_wilayah(text) from anon;
grant execute on function public.admin_tagihan_per_wilayah(text) to authenticated;

-- 5g. admin_tagihan_biller_per_wilayah ---------------------------------------------
create or replace function public.admin_tagihan_biller_per_wilayah(p_wilayah text, p_period text default null)
returns table(wilayah text, biller_id text, biller_name text, customer_count bigint, billing_count bigint, paid_count bigint, unpaid_count bigint, total_amount numeric, unpaid_amount numeric, period_used text)
language plpgsql
security definer
set search_path to ''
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
    scoped as (
        select c.id as customer_id, c.biller_id, wm.wilayah
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
        where (v_scope is null or coalesce(c.ulp_id, public.ulp_legacy_id()) = v_scope)
          and (btrim(coalesce(p_wilayah, '')) = ''
             or lower(wm.wilayah) = lower(btrim(p_wilayah)))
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

revoke all on function public.admin_tagihan_biller_per_wilayah(text, text) from anon;
grant execute on function public.admin_tagihan_biller_per_wilayah(text, text) to authenticated;

-- 5h. admin_live_biller_locations --------------------------------------------------
create or replace function public.admin_live_biller_locations()
returns table(profile_id uuid, biller_id text, username text, full_name text, role text, region_name text, ulp_name text, latitude double precision, longitude double precision, accuracy_m double precision, recorded_at timestamp with time zone, age_seconds double precision)
language plpgsql
security definer
set search_path to 'public'
as $$
declare
    v_me public.profiles%rowtype;
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;
    select * into v_me from public.profiles where id = auth.uid() limit 1;
    if v_me.id is null or v_me.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_me.role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'Unauthorized role';
    end if;

    return query
    select
        l.profile_id,
        coalesce(l.biller_id, p.biller_id),
        coalesce(l.username, p.username),
        coalesce(l.full_name, p.full_name),
        p.role::text,
        coalesce(r.name, p.region_id),
        coalesce(u.name, p.ulp_id),
        l.latitude,
        l.longitude,
        l.accuracy_m,
        l.recorded_at,
        extract(epoch from (now() - l.recorded_at))::double precision
    from public.biller_live_locations l
    join public.profiles p on p.id = l.profile_id
    left join public.regions r on r.id::text = p.region_id
    left join public.ulps u on u.id::text = p.ulp_id
    where p.active = true
      and (
          (v_me.role = 'ADMIN'::public.user_role
           and (v_me.ulp_id is null
                or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id))
          or (v_me.role = 'SUPERVISOR'::public.user_role
              and coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id)
      )
    order by l.recorded_at desc
    limit 500;
end;
$$;

revoke all on function public.admin_live_biller_locations() from anon;
grant execute on function public.admin_live_biller_locations() to authenticated;

-- 5i. admin_list_audit_logs --------------------------------------------------------
create or replace function public.admin_list_audit_logs(p_search text default '', p_limit integer default 100, p_offset integer default 0)
returns table(id text, action text, module text, actor_id uuid, actor_name text, actor_role text, entity text, entity_id text, details text, result text, created_at timestamp with time zone)
language plpgsql
stable
security definer
set search_path to 'public'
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

-- 5j. admin_set_profile_active — target harus dalam scope ULP admin per-ULP ---------
create or replace function public.admin_set_profile_active(p_user_id uuid, p_active boolean)
returns boolean
language plpgsql
security definer
set search_path to ''
as $$
declare v_role text;
declare v_scope text := public.current_admin_ulp_scope();
declare v_target_ulp text;
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role from public.profiles p where p.id = auth.uid() and p.active = true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;
    if p_user_id = auth.uid() and p_active = false then raise exception 'CANNOT_DISABLE_SELF'; end if;

    select coalesce(t.ulp_id, public.ulp_legacy_id()) into v_target_ulp
    from public.profiles t where t.id = p_user_id limit 1;
    if v_target_ulp is null then raise exception 'USER_NOT_FOUND'; end if;
    if v_scope is not null and v_target_ulp <> v_scope then
        raise exception 'FORBIDDEN_ULP_SCOPE';
    end if;

    update public.profiles set active = p_active, updated_at = timezone('utc', now()) where id = p_user_id;
    if not found then raise exception 'USER_NOT_FOUND'; end if;
    insert into public.audit_logs(action,user_id,entity,entity_id,details,biller_id,ulp_id)
    select 'UPDATE_PROFILE_STATUS',auth.uid(),'PROFILE',p_user_id::text,'active='||p_active,p.biller_id,p.ulp_id
    from public.profiles p where p.id=p_user_id limit 1;
    return true;
end;
$$;

revoke all on function public.admin_set_profile_active(uuid, boolean) from public, anon;
grant execute on function public.admin_set_profile_active(uuid, boolean) to authenticated;

-- 5k. admin_sync_customers — paksa/validasi ULP per baris utk admin per-ULP ---------
create or replace function public.admin_sync_customers(p_customers jsonb, p_job_id uuid default null)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $$
declare
    v_role text; v_scope text := public.current_admin_ulp_scope();
    v_customer jsonb; v_idpel text; v_biller_id text; v_ulp_id text; v_rbm_code text;
    v_exist_ulp text;
    v_name text; v_address text; v_tariff text; v_phone text; v_status text; v_power integer;
    v_lat double precision; v_lon double precision; v_coordinate extensions.geography;
    v_exists boolean; v_total integer := 0; v_inserted integer := 0; v_updated integer := 0; v_failed integer := 0; v_skipped integer := 0;
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role from public.profiles p where p.id = auth.uid() and p.active = true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;
    if p_customers is null or jsonb_typeof(p_customers) <> 'array' then raise exception 'INVALID_CUSTOMER_PAYLOAD_ARRAY'; end if;
    for v_customer in select value from jsonb_array_elements(p_customers)
    loop
        v_total := v_total + 1;
        begin
            v_idpel := nullif(btrim(coalesce(v_customer->>'id_pelanggan', v_customer->>'idpel')), '');
            if v_idpel is null then raise exception 'IDPEL_REQUIRED'; end if;
            v_name := nullif(btrim(coalesce(v_customer->>'name', v_customer->>'nama')), '');
            v_address := coalesce(v_customer->>'address', v_customer->>'alamat', '');
            v_tariff := coalesce(nullif(btrim(coalesce(v_customer->>'tariff', v_customer->>'tarif')), ''), '');
            v_phone := coalesce(v_customer->>'phone', v_customer->>'no_hp', '');
            v_status := upper(coalesce(nullif(btrim(v_customer->>'status'), ''), 'ACTIVE'));
            v_power := nullif(regexp_replace(coalesce(v_customer->>'power', v_customer->>'daya', ''),'[^0-9-]','','g'),'')::integer;
            v_biller_id := nullif(btrim(v_customer->>'biller_id'), '');
            v_ulp_id := nullif(btrim(coalesce(v_customer->>'ulp_id', v_customer->>'ulp')), '');
            v_rbm_code := nullif(btrim(coalesce(v_customer->>'rbm_code', v_customer->>'rbm')), '');
            v_lat := nullif(btrim(v_customer->>'latitude'), '')::double precision;
            v_lon := nullif(btrim(v_customer->>'longitude'), '')::double precision;
            if v_lat is not null and v_lon is not null and v_lat between -90 and 90 and v_lon between -180 and 180 then
                v_coordinate := extensions.st_setsrid(extensions.st_makepoint(v_lon, v_lat), 4326)::extensions.geography;
            else
                v_coordinate := null;
            end if;

            -- SCOPE PER-ULP: baris dengan ulp_id lain ditolak; tanpa ulp_id dipaksa ke scope.
            if v_scope is not null then
                if v_ulp_id is not null and v_ulp_id <> v_scope then
                    raise exception 'ULP_MISMATCH:%', v_idpel;
                end if;
                v_ulp_id := v_scope;
            end if;

            select c.ulp_id into v_exist_ulp from public.customers c where c.id_pelanggan = v_idpel limit 1;
            v_exists := v_exist_ulp is not null or exists (select 1 from public.customers c2 where c2.id_pelanggan = v_idpel);
            if v_scope is not null and v_exists
               and coalesce(v_exist_ulp, public.ulp_legacy_id()) <> v_scope then
                raise exception 'ULP_MISMATCH_EXISTING:%', v_idpel;
            end if;

            insert into public.customers (id,id_pelanggan,nama,alamat,tarif,daya,koordinat,no_hp,status,biller_id,ulp_id,rbm_code,updated_at)
            values (gen_random_uuid(),v_idpel,coalesce(v_name,''),v_address,v_tariff,coalesce(v_power,0),v_coordinate,v_phone,v_status,v_biller_id,v_ulp_id,v_rbm_code,timezone('utc',now()))
            on conflict (id_pelanggan) do update set
                nama = coalesce(nullif(excluded.nama,''),public.customers.nama),
                alamat = case when excluded.alamat <> '' then excluded.alamat else public.customers.alamat end,
                tarif = case when excluded.tarif <> '' then excluded.tarif else public.customers.tarif end,
                daya = case when excluded.daya is not null and excluded.daya > 0 then excluded.daya else public.customers.daya end,
                koordinat = coalesce(excluded.koordinat,public.customers.koordinat),
                no_hp = case when excluded.no_hp <> '' then excluded.no_hp else public.customers.no_hp end,
                status = case when excluded.status <> '' then excluded.status else public.customers.status end,
                biller_id = coalesce(excluded.biller_id,public.customers.biller_id),
                ulp_id = coalesce(excluded.ulp_id,public.customers.ulp_id),
                rbm_code = coalesce(excluded.rbm_code,public.customers.rbm_code),
                updated_at = timezone('utc',now());
            if v_exists then v_updated := v_updated + 1; else v_inserted := v_inserted + 1; end if;
        exception when others then
            v_failed := v_failed + 1;
            if p_job_id is not null then
                insert into public.sync_error_logs(job_id,record_identifier,error_type,error_message)
                values (p_job_id,coalesce(v_idpel,'<unknown>'),'CUSTOMER_SYNC_ERROR',sqlerrm);
            end if;
        end;
    end loop;
    if p_job_id is not null then
        update public.sync_jobs set status=case when v_failed>0 then 'FAILED' else 'COMPLETED' end,
            completed_at=timezone('utc',now()),total_records=v_total,inserted_records=v_inserted,updated_records=v_updated,
            skipped_records=v_skipped,failed_records=v_failed,error_count=v_failed where id=p_job_id;
    end if;
    return jsonb_build_object('total',v_total,'inserted',v_inserted,'updated',v_updated,'skipped',v_skipped,'failed',v_failed);
end;
$$;

revoke all on function public.admin_sync_customers(jsonb, uuid) from public, anon;
grant execute on function public.admin_sync_customers(jsonb, uuid) to authenticated;

-- 5l. admin_sync_billings — validasi ULP customer utk admin per-ULP -----------------
create or replace function public.admin_sync_billings(p_billings jsonb, p_job_id uuid default null)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $$
declare
    v_role text; v_scope text := public.current_admin_ulp_scope();
    v_billing jsonb; v_idpel text; v_period text; v_status text; v_category text; v_source text; v_external_reference text;
    v_biller_id text; v_ulp_id text; v_rbm_code text; v_customer_id uuid; v_existing_status text;
    v_amount numeric; v_admin_bank numeric; v_penalty numeric; v_due_date date; v_exists boolean;
    v_total integer:=0; v_inserted integer:=0; v_updated integer:=0; v_failed integer:=0; v_skipped integer:=0;
begin
    if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
    select p.role::text into v_role from public.profiles p where p.id=auth.uid() and p.active=true limit 1;
    if v_role is distinct from 'ADMIN' then raise exception 'FORBIDDEN_ADMIN_ONLY'; end if;
    if p_billings is null or jsonb_typeof(p_billings) <> 'array' then raise exception 'INVALID_BILLING_PAYLOAD_ARRAY'; end if;
    for v_billing in select value from jsonb_array_elements(p_billings)
    loop
        v_total:=v_total+1;
        begin
            v_idpel:=nullif(btrim(coalesce(v_billing->>'id_pelanggan',v_billing->>'idpel')),'');
            v_period:=nullif(btrim(v_billing->>'period'),'');
            if v_idpel is null or v_period is null then raise exception 'IDPEL_AND_PERIOD_REQUIRED'; end if;
            select c.id,c.biller_id,c.ulp_id,c.rbm_code into v_customer_id,v_biller_id,v_ulp_id,v_rbm_code from public.customers c where c.id_pelanggan=v_idpel limit 1;
            if v_customer_id is null then raise exception 'CUSTOMER_NOT_FOUND:%',v_idpel; end if;

            -- SCOPE PER-ULP: tolak baris yang customer-nya di luar ULP admin.
            if v_scope is not null and coalesce(v_ulp_id, public.ulp_legacy_id()) <> v_scope then
                raise exception 'ULP_MISMATCH:%', v_idpel;
            end if;

            v_amount:=nullif(btrim(v_billing->>'amount'),'')::numeric;
            if v_amount is null or v_amount<0 then raise exception 'INVALID_AMOUNT:%',v_idpel; end if;
            v_admin_bank:=coalesce(nullif(btrim(v_billing->>'admin_bank'),'')::numeric,0);
            if nullif(btrim(v_billing->>'total_amount'),'') is not null
               and (v_billing->>'total_amount')::numeric <> v_amount + v_admin_bank
            then
                raise exception 'TOTAL_AMOUNT_MISMATCH:%',v_idpel;
            end if;
            v_penalty:=coalesce(nullif(btrim(v_billing->>'penalty'),'')::numeric,0);
            v_due_date:=nullif(btrim(v_billing->>'due_date'),'')::date;
            v_category:=upper(coalesce(nullif(btrim(v_billing->>'category'),''),'PREVENTIF'));
            if v_category not in ('PREVENTIF','KOREKTIF','IRISAN') then raise exception 'INVALID_CATEGORY:%',v_category; end if;
            v_status:=upper(coalesce(nullif(btrim(v_billing->>'status'),''),'UNPAID'));
            if v_status in ('LUNAS','SETTLED','SUCCESS') then v_status:='PAID'; end if;
            if v_status in ('BELUM_BAYAR','OUTSTANDING') then v_status:='UNPAID'; end if;
            if v_status not in ('PAID','UNPAID') then raise exception 'INVALID_STATUS:%',v_status; end if;
            v_source:=coalesce(nullif(btrim(v_billing->>'source'),''),'ADMIN_SYNC');
            v_external_reference:=nullif(btrim(v_billing->>'external_reference'),'');
            select b.status into v_existing_status from public.billings b where b.customer_id=v_customer_id and b.period=v_period limit 1;
            if v_existing_status='PAID' and v_status<>'PAID' then v_skipped:=v_skipped+1; continue; end if;
            v_exists:=v_existing_status is not null;
            insert into public.billings (id,customer_id,period,amount,admin_bank,penalty,category,status,due_date,biller_id,ulp_id,rbm_code,source,external_reference,synced_at,updated_at)
            values (gen_random_uuid(),v_customer_id,v_period,v_amount,v_admin_bank,v_penalty,v_category,v_status,v_due_date,v_biller_id,v_ulp_id,v_rbm_code,v_source,v_external_reference,timezone('utc',now()),timezone('utc',now()))
            on conflict (customer_id,period) do update set
                amount=excluded.amount,admin_bank=excluded.admin_bank,penalty=excluded.penalty,category=excluded.category,
                status=case when public.billings.status='PAID' and excluded.status<>'PAID' then public.billings.status else excluded.status end,
                due_date=coalesce(excluded.due_date,public.billings.due_date),biller_id=coalesce(excluded.biller_id,public.billings.biller_id),
                ulp_id=coalesce(excluded.ulp_id,public.billings.ulp_id),rbm_code=coalesce(excluded.rbm_code,public.billings.rbm_code),source=excluded.source,
                external_reference=coalesce(excluded.external_reference,public.billings.external_reference),synced_at=timezone('utc',now()),updated_at=timezone('utc',now());
            if v_exists then v_updated:=v_updated+1; else v_inserted:=v_inserted+1; end if;
        exception when others then
            v_failed:=v_failed+1;
            if p_job_id is not null then
                insert into public.sync_error_logs(job_id,record_identifier,error_type,error_message)
                values (p_job_id,coalesce(v_idpel,'<unknown>')||'_'||coalesce(v_period,'<unknown>'),'BILLING_SYNC_ERROR',sqlerrm);
            end if;
        end;
    end loop;
    if p_job_id is not null then
        update public.sync_jobs set status=case when v_failed>0 then 'FAILED' else 'COMPLETED' end,
          completed_at=timezone('utc',now()),total_records=v_total,inserted_records=v_inserted,updated_records=v_updated,
          skipped_records=v_skipped,failed_records=v_failed,error_count=v_failed where id=p_job_id;
    end if;
    return jsonb_build_object('total',v_total,'inserted',v_inserted,'updated',v_updated,'skipped',v_skipped,'failed',v_failed);
end;
$$;

revoke all on function public.admin_sync_billings(jsonb, uuid) from public, anon;
grant execute on function public.admin_sync_billings(jsonb, uuid) to authenticated;

-- 5m. admin_run_integrity_audit — diagnostik global; diblokir utk admin per-ULP ------
create or replace function public.admin_run_integrity_audit()
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
    v_findings jsonb := '[]'::jsonb;
    v_issues   integer := 0;
    v_checked  timestamptz := now();
begin
    perform public.admin_assert_access(false); -- ADMIN saja
    if public.current_admin_ulp_scope() is not null then
        raise exception 'FORBIDDEN_GLOBAL_OPERATION' using errcode = '42501';
    end if;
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

-- 5n. admin_refresh_master_customers — global; diblokir utk admin per-ULP -----------
create or replace function public.admin_refresh_master_customers()
returns jsonb
language plpgsql
security definer
set search_path to ''
as $$
declare
    v_role text;
    r record;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    select p.role::text into v_role
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1;
    if v_role is distinct from 'ADMIN' then
        raise exception 'FORBIDDEN_ADMIN_ONLY';
    end if;
    if public.current_admin_ulp_scope() is not null then
        raise exception 'FORBIDDEN_GLOBAL_OPERATION';
    end if;
    select * into r from public.refresh_master_customers();
    return jsonb_build_object(
        'total', coalesce(r.source_rows, 0),
        'inserted', 0,
        'updated', coalesce(r.upserted_rows, 0),
        'skipped', 0,
        'failed', coalesce(r.unmatched_billers, 0),
        'unmatched_billers', coalesce(r.unmatched_billers, 0)
    );
end;
$$;

revoke all on function public.admin_refresh_master_customers() from public, anon;
grant execute on function public.admin_refresh_master_customers() to authenticated;

-- 5o. search_global_customers — BILLER TETAP GLOBAL (preseden, jalur BILLER tidak
--     diubah); ADMIN/SUPERVISOR per-ULP di-scope ke ULP-nya. -------------------------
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

-- -----------------------------------------------------------------------------
-- 6. VERIFIKASI CEPAT DALAM TRANSAKSI
-- -----------------------------------------------------------------------------
do $$
declare
    n_53517_profiles integer; n_53511_profiles integer;
    n_53517_billers integer; n_53511_billers integer;
    n_other_billers integer;
begin
    select count(*) into n_53517_profiles from public.profiles where ulp_id = '13db0839-386a-4b4c-9429-f442bbc26208';
    select count(*) into n_53511_profiles from public.profiles where ulp_id = 'c7c2bd75-43e7-418b-b999-2ef873883def';
    select count(*) into n_53517_billers from public.billers where ulp_id = '13db0839-386a-4b4c-9429-f442bbc26208';
    select count(*) into n_53511_billers from public.billers where ulp_id = 'c7c2bd75-43e7-418b-b999-2ef873883def';
    select count(*) into n_other_billers from public.billers where ulp_id is null;

    if n_53517_profiles < 44 then raise exception 'V1: profiles 53517 belum ter-backfill (%.%)', n_53517_profiles, n_53511_profiles; end if;
    if n_53517_billers < 44 then raise exception 'V2: billers 53517 belum ter-backfill (%)', n_53517_billers; end if;
    if n_53511_billers < 105 then raise exception 'V3: billers 53511 belum ter-backfill (%)', n_53511_billers; end if;
    raise notice 'V-OK profiles: 53517=% 53511=%', n_53517_profiles, n_53511_profiles;
    raise notice 'V-OK billers : 53517=% 53511=% legacy_NULL=%', n_53517_billers, n_53511_billers, n_other_billers;
end $$;

commit;

-- =============================================================================
-- ROLLBACK (jalankan manual bila perlu — JANGAN dieksekusi otomatis)
-- =============================================================================
-- 1) Kembalikan ulp_id mapping:
--    update public.profiles p set ulp_id = b.ulp_id from public._bak_phase81_profiles b where p.id = b.id and p.ulp_id is distinct from b.ulp_id;
--    update public.billers  x set ulp_id = b.ulp_id from public._bak_phase81_billers  b where x.id = b.id and x.ulp_id is distinct from b.ulp_id;
--    (ulp_id Rahmat: update public.profiles set ulp_id = null where id = '18552ac2-27da-4cf0-9f4a-d75cb32cec18';)
--    (Hapus akun Andri: delete from public.profiles where id in (select id from auth.users where email='o85221712490@gmail.com');
--     delete from auth.identities where user_id in (select id from auth.users where email='o85221712490@gmail.com');
--     delete from auth.users where email='o85221712490@gmail.com';)
-- 2) Kembalikan definisi policy lama: lihat /root/admin_dump_policies.txt (dump pra-ubah)
--    dan definisi fungsi lama di /root/admin_dump_fn.txt (pg_get_functiondef semuanya).
-- 3) Helper baru dinonaktifkan cukup dgn membuat policy/fungsi lama kembali
--    (helper tidak dipakai lagi setelah restore).
-- =============================================================================
