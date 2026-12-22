-- ============================================================================
-- PHASE 117 - RINGKASAN PELUNASAN HARI INI (SEMUA PERIODE)
-- ----------------------------------------------------------------------------
-- Dipakai dashboard Android untuk strip "Hari ini":
--   * menghitung semua baris billings yang menjadi PAID pada tanggal berjalan,
--     TANPA memfilter periode aktif;
--   * periode lama dan IRISAN 2/3/4 bulan ikut masuk total;
--   * periode aktif hanya dipakai untuk memisahkan rincian, bukan untuk
--     mengeluarkan baris dari hitungan.
--
-- Sumber waktu pelunasan:
--   COALESCE(b.synced_at, b.updated_at) pada zona Asia/Jakarta.
--   synced_at diutamakan karena merupakan waktu status disinkronkan dari
--   provider; updated_at menjadi fallback untuk baris manual.
--
-- Scope role mengikuti aturan aplikasi:
--   ADMIN global  -> semua ULP
--   ADMIN ULP     -> ULP profil
--   SUPERVISOR    -> ULP profil (tanpa ULP = tidak ada data)
--   BILLER        -> biller_id sendiri
--
-- Read-only. Tidak ada perubahan tabel, trigger, atau data.
-- ============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.app_daily_collection_summary(
    p_active_period text DEFAULT NULL,
    p_date date DEFAULT NULL
)
RETURNS TABLE (
    paid_amount numeric,
    paid_count bigint,
    paid_customers bigint,
    current_period_amount numeric,
    current_period_count bigint,
    old_period_amount numeric,
    old_period_count bigint,
    two_month_amount numeric,
    two_month_count bigint,
    three_month_amount numeric,
    three_month_count bigint,
    four_month_amount numeric,
    four_month_count bigint,
    irisan_amount numeric,
    irisan_count bigint
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $function$
DECLARE
    v_role   text;
    v_biller text;
    v_ulp    text;
    v_period text;
    v_date   date;
BEGIN
    v_role := upper(coalesce(private.current_user_role()::text, ''));
    v_biller := nullif(btrim(coalesce(private.current_user_biller_id(), '')), '');
    v_ulp := nullif(btrim(coalesce(private.current_user_ulp_id(), '')), '');
    v_period := coalesce(
        nullif(btrim(coalesce(p_active_period, '')), ''),
        to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
    );
    v_date := coalesce(p_date, (now() AT TIME ZONE 'Asia/Jakarta')::date);

    IF v_period !~ '^[0-9]{6}$' THEN
        RAISE EXCEPTION 'INVALID_PERIOD' USING ERRCODE = '22023';
    END IF;

    RETURN QUERY
    SELECT
        coalesce(sum(b.amount), 0)::numeric AS paid_amount,
        count(*)::bigint AS paid_count,
        count(DISTINCT coalesce(b.customer_id::text, b.id::text))::bigint AS paid_customers,
        coalesce(sum(b.amount) FILTER (WHERE b.period = v_period), 0)::numeric AS current_period_amount,
        count(*) FILTER (WHERE b.period = v_period)::bigint AS current_period_count,
        coalesce(sum(b.amount) FILTER (WHERE b.period IS DISTINCT FROM v_period), 0)::numeric AS old_period_amount,
        count(*) FILTER (WHERE b.period IS DISTINCT FROM v_period)::bigint AS old_period_count,
        coalesce(sum(b.amount) FILTER (WHERE coalesce(b.period_months, 1) = 2), 0)::numeric AS two_month_amount,
        count(*) FILTER (WHERE coalesce(b.period_months, 1) = 2)::bigint AS two_month_count,
        coalesce(sum(b.amount) FILTER (WHERE coalesce(b.period_months, 1) = 3), 0)::numeric AS three_month_amount,
        count(*) FILTER (WHERE coalesce(b.period_months, 1) = 3)::bigint AS three_month_count,
        coalesce(sum(b.amount) FILTER (WHERE coalesce(b.period_months, 1) = 4), 0)::numeric AS four_month_amount,
        count(*) FILTER (WHERE coalesce(b.period_months, 1) = 4)::bigint AS four_month_count,
        coalesce(sum(b.amount) FILTER (WHERE upper(coalesce(b.category, '')) = 'IRISAN'), 0)::numeric AS irisan_amount,
        count(*) FILTER (WHERE upper(coalesce(b.category, '')) = 'IRISAN')::bigint AS irisan_count
    FROM public.billings b
    WHERE upper(coalesce(b.status, '')) = 'PAID'
      AND coalesce(b.amount, 0) > 0
      AND b.period ~ '^[0-9]{6}$'
      AND b.period <> '209912'
      AND (coalesce(b.synced_at, b.updated_at) AT TIME ZONE 'Asia/Jakarta')::date = v_date
      AND (
          (v_role = 'ADMIN' AND v_ulp IS NULL)
          OR (
              v_role IN ('ADMIN', 'SUPERVISOR')
              AND v_ulp IS NOT NULL
              AND coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp
          )
          OR (
              v_role = 'BILLER'
              AND v_biller IS NOT NULL
              AND lower(btrim(b.biller_id)) = lower(v_biller)
          )
      );
END;
$function$;

COMMENT ON FUNCTION public.app_daily_collection_summary(text, date) IS
    'Ringkasan pelunasan hari ini untuk dashboard Android: semua periode, termasuk IRISAN 2/3/4 bulan, terscope role.';

REVOKE ALL ON FUNCTION public.app_daily_collection_summary(text, date) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.app_daily_collection_summary(text, date) TO authenticated, service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
