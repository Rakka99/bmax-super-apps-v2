-- =============================================================================
-- PHASE 82 — BACKOFFICE BILLING TOTALS (READ-ONLY, SCOPED)
-- =============================================================================
-- Tujuan:
--   Ringkasan operasional backoffice membutuhkan total rupiah tagihan dan
--   tunggakan untuk satu periode tanpa memanggil admin_get_operational_counts
--   yang terlalu berat untuk statement timeout API Supabase.
--
-- Scope:
--   * ADMIN global (ulp_id NULL) -> semua ULP.
--   * ADMIN per-ULP -> hanya ULP profil.
--   * SUPERVISOR -> hanya ULP profil; tanpa ULP mengembalikan nol.
--   * BILLER dan anon ditolak oleh admin_assert_access(true).
--
-- Catatan:
--   * Ini hanya fungsi baca; tidak mengubah policy, data, atau RLS.
--   * Nilai yang dijumlahkan adalah public.billings.amount, konsisten dengan
--     field rptag_period/unpaid_rptag_period pada admin_get_operational_counts.
-- =============================================================================

begin;

create or replace function public.backoffice_billing_totals(p_period text default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_role          text;
    v_scope         text;
    v_period        text := nullif(btrim(coalesce(p_period, '')), '');
    v_billings      bigint := 0;
    v_paid          bigint := 0;
    v_unpaid        bigint := 0;
    v_total         numeric := 0;
    v_total_paid    numeric := 0;
    v_total_unpaid  numeric := 0;
begin
    v_role := public.admin_assert_access(true);
    v_scope := public.current_admin_ulp_scope();

    if v_period is not null and v_period !~ '^[0-9]{6}$' then
        raise exception 'INVALID_PERIOD' using errcode = '22023';
    end if;

    -- Supervisor tanpa ULP tidak boleh jatuh ke cabang global.
    if v_role = 'SUPERVISOR' and v_scope is null then
        return jsonb_build_object(
            'period', null,
            'billings_period', 0,
            'paid_period', 0,
            'unpaid_period', 0,
            'total_billed', 0,
            'total_paid', 0,
            'total_unpaid', 0
        );
    end if;

    if v_period is null then
        select max(b.period)
        into v_period
        from public.billings b
        where b.period ~ '^[0-9]{6}$'
          and (
              v_scope is null
              or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope
          );
    end if;

    if v_period is not null then
        select
            count(*),
            count(*) filter (where b.status = 'PAID'),
            count(*) filter (where b.status <> 'PAID'),
            coalesce(sum(b.amount), 0),
            coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0),
            coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0)
        into
            v_billings,
            v_paid,
            v_unpaid,
            v_total,
            v_total_paid,
            v_total_unpaid
        from public.billings b
        where b.period = v_period
          and (
              v_scope is null
              or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope
          );
    end if;

    return jsonb_build_object(
        'period', v_period,
        'billings_period', v_billings,
        'paid_period', v_paid,
        'unpaid_period', v_unpaid,
        'total_billed', v_total,
        'total_paid', v_total_paid,
        'total_unpaid', v_total_unpaid
    );
end;
$$;

revoke all on function public.backoffice_billing_totals(text) from public, anon;
grant execute on function public.backoffice_billing_totals(text) to authenticated;

comment on function public.backoffice_billing_totals(text)
is 'Read-only scoped aggregate of public.billings for the backoffice operational summary.';

commit;
