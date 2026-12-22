-- =============================================================================
-- PHASE 84 — BACKOFFICE BILLING METRIC CONTRACT (READ-ONLY, SCOPED)
-- =============================================================================
-- Tujuan:
--   Dashboard backoffice membutuhkan RPTAG dan total invoice sebagai dua
--   metrik terpisah, plus kolektibilitas berdasarkan jumlah tagihan dan nilai
--   invoice. RPC phase 82 hanya mengembalikan RPTAG (billings.amount).
--
-- Definisi:
--   * RPTAG         = sum(billings.amount)
--   * Total invoice = sum(coalesce(billings.total_amount,
--                                  coalesce(amount, 0) + admin_bank + penalty))
--   * Kolektibilitas jumlah = paid_period / billings_period
--   * Kolektibilitas nilai  = invoice_paid / invoice_period
--
-- Scope (tidak berubah dari phase 82):
--   * ADMIN global (ulp_id NULL) -> semua ULP.
--   * ADMIN per-ULP -> hanya ULP profil.
--   * SUPERVISOR -> hanya ULP profil; tanpa ULP mengembalikan nol.
--   * BILLER dan anon ditolak oleh admin_assert_access(true).
--
-- Catatan:
--   * Ini hanya fungsi baca; tidak mengubah policy, data, atau RLS.
--   * Key lama total_billed/total_paid/total_unpaid dipertahankan sebagai
--     alias RPTAG agar pemanggil phase 82 tidak rusak.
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
    v_rptag         numeric := 0;
    v_rptag_paid    numeric := 0;
    v_rptag_unpaid  numeric := 0;
    v_invoice       numeric := 0;
    v_invoice_paid  numeric := 0;
    v_invoice_unpaid numeric := 0;
    v_rate_count    numeric := 0;
    v_rate_amount   numeric := 0;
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
            'rptag_period', 0,
            'rptag_paid', 0,
            'rptag_unpaid', 0,
            'invoice_period', 0,
            'invoice_paid', 0,
            'invoice_unpaid', 0,
            'collection_rate_count', 0,
            'collection_rate_amount', 0,
            -- Alias kompatibilitas phase 82.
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
            coalesce(sum(coalesce(b.amount, 0)), 0),
            coalesce(sum(coalesce(b.amount, 0)) filter (where b.status = 'PAID'), 0),
            coalesce(sum(coalesce(b.amount, 0)) filter (where b.status <> 'PAID'), 0),
            coalesce(sum(
                coalesce(
                    b.total_amount,
                    coalesce(b.amount, 0) + b.admin_bank + b.penalty
                )
            ), 0),
            coalesce(sum(
                coalesce(
                    b.total_amount,
                    coalesce(b.amount, 0) + b.admin_bank + b.penalty
                )
            ) filter (where b.status = 'PAID'), 0),
            coalesce(sum(
                coalesce(
                    b.total_amount,
                    coalesce(b.amount, 0) + b.admin_bank + b.penalty
                )
            ) filter (where b.status <> 'PAID'), 0)
        into
            v_billings,
            v_paid,
            v_unpaid,
            v_rptag,
            v_rptag_paid,
            v_rptag_unpaid,
            v_invoice,
            v_invoice_paid,
            v_invoice_unpaid
        from public.billings b
        where b.period = v_period
          and (
              v_scope is null
              or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_scope
          );
    end if;

    if v_billings > 0 then
        v_rate_count := least(
            100,
            greatest(0, round((v_paid::numeric / v_billings::numeric) * 100, 2))
        );
    end if;

    if v_invoice > 0 then
        v_rate_amount := least(
            100,
            greatest(0, round((v_invoice_paid / v_invoice) * 100, 2))
        );
    end if;

    return jsonb_build_object(
        'period', v_period,
        'billings_period', v_billings,
        'paid_period', v_paid,
        'unpaid_period', v_unpaid,
        'rptag_period', v_rptag,
        'rptag_paid', v_rptag_paid,
        'rptag_unpaid', v_rptag_unpaid,
        'invoice_period', v_invoice,
        'invoice_paid', v_invoice_paid,
        'invoice_unpaid', v_invoice_unpaid,
        'collection_rate_count', v_rate_count,
        'collection_rate_amount', v_rate_amount,
        -- Alias kompatibilitas phase 82.
        'total_billed', v_rptag,
        'total_paid', v_rptag_paid,
        'total_unpaid', v_rptag_unpaid
    );
end;
$$;

revoke all on function public.backoffice_billing_totals(text) from public, anon;
grant execute on function public.backoffice_billing_totals(text) to authenticated;

comment on function public.backoffice_billing_totals(text)
is 'Read-only scoped billing contract: RPTAG, total invoice, and count/amount collection rates for the backoffice operational summary.';

commit;
