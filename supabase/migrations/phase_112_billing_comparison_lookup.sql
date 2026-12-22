-- =============================================================================
-- phase_112: LOOKUP PERBANDINGAN TAGIHAN UNTUK KARTU PELANGGAN
-- =============================================================================
-- Dipakai halaman Info Pelanggan & Tagihan untuk menampilkan indikator panah
-- NAIK/TURUN per pelanggan tanpa menarik daftar perbandingan penuh.
--
-- Input : periode berjalan, periode sebelumnya, daftar IDPEL pada halaman yang tampil.
-- Output: array JSONB berisi nominal dua periode, selisih, persen, status, kategori,
--         dan change_type (UP/DOWN/SAME/NEW/MISSING/UNAVAILABLE) per pelanggan.
--
-- Keamanan & kontrak sama dengan phase_111:
--   * SECURITY DEFINER + scope eksplisit role/biller/ULP.
--   * RPTAG = billings.amount; nominal NULL tidak dianggap nol.
--   * Read-only, tanpa DDL tabel.
-- =============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.app_billing_comparison_lookup(
    p_period   text,
    p_previous text DEFAULT NULL,
    p_idpels   text[] DEFAULT '{}'
) RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_prev        text;
    v_role        text;
    v_biller      text;
    v_ulp         text;
    v_admin_scope text;
    v_legacy_ulp  text;
    v_jwt_role    text;
    v_all         boolean := false;
BEGIN
    IF p_period IS NULL OR p_period !~ '^[0-9]{6}$' THEN
        RAISE EXCEPTION 'p_period harus berformat YYYYMM';
    END IF;

    IF p_previous IS NULL OR btrim(p_previous) = '' THEN
        v_prev := to_char(
            (to_date(p_period, 'YYYYMM') - interval '1 month'),
            'YYYYMM'
        );
    ELSE
        IF btrim(p_previous) !~ '^[0-9]{6}$' THEN
            RAISE EXCEPTION 'p_previous harus berformat YYYYMM';
        END IF;
        v_prev := btrim(p_previous);
    END IF;

    IF p_idpels IS NULL OR coalesce(array_length(p_idpels, 1), 0) = 0 THEN
        RETURN '[]'::jsonb;
    END IF;

    v_role        := public.current_profile_role();
    v_biller      := public.current_profile_biller_id();
    v_ulp         := public.current_profile_ulp_id();
    v_admin_scope := public.current_admin_ulp_scope();
    v_legacy_ulp  := public.ulp_legacy_id();
    v_jwt_role    := coalesce(
        nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'role',
        ''
    );
    v_all := (session_user = 'postgres')
          OR (v_jwt_role = 'service_role')
          OR (v_role = 'ADMIN' AND v_admin_scope IS NULL);

    RETURN coalesce((
        WITH cur AS (
            SELECT b.customer_id, b.amount, b.status, b.category,
                   b.rbm_code, b.biller_id
            FROM public.billings b
            WHERE b.period = p_period
              AND (
                  v_all
                  OR (v_role = 'ADMIN' AND v_admin_scope IS NOT NULL
                      AND coalesce(b.ulp_id, v_legacy_ulp) = v_admin_scope)
                  OR (v_role = 'SUPERVISOR'
                      AND coalesce(b.ulp_id, v_legacy_ulp) = v_ulp)
                  OR (v_role = 'BILLER'
                      AND lower(btrim(b.biller_id)) = lower(btrim(v_biller))
                      AND NOT public.is_shared_supervisor_rbm(b.rbm_code))
              )
        ),
        prev AS (
            SELECT b.customer_id, b.amount, b.status, b.category,
                   b.rbm_code, b.biller_id
            FROM public.billings b
            WHERE b.period = v_prev
              AND (
                  v_all
                  OR (v_role = 'ADMIN' AND v_admin_scope IS NOT NULL
                      AND coalesce(b.ulp_id, v_legacy_ulp) = v_admin_scope)
                  OR (v_role = 'SUPERVISOR'
                      AND coalesce(b.ulp_id, v_legacy_ulp) = v_ulp)
                  OR (v_role = 'BILLER'
                      AND lower(btrim(b.biller_id)) = lower(btrim(v_biller))
                      AND NOT public.is_shared_supervisor_rbm(b.rbm_code))
              )
        ),
        rows AS (
            SELECT c.id AS customer_id,
                   c.id_pelanggan,
                   coalesce(c.nama, '') AS nama,
                   coalesce(cur.rbm_code, prev.rbm_code, c.rbm_code) AS rbm_code,
                   coalesce(cur.biller_id, prev.biller_id, c.biller_id) AS biller_id,
                   prev.amount   AS prev_amount,
                   prev.status   AS prev_status,
                   prev.category AS prev_category,
                   cur.amount    AS cur_amount,
                   cur.status    AS cur_status,
                   cur.category  AS cur_category,
                   CASE
                     WHEN prev.amount IS NOT NULL AND cur.amount IS NOT NULL
                       THEN cur.amount - prev.amount
                     WHEN prev.status IS NOT NULL AND cur.status IS NOT NULL
                       THEN NULL
                     WHEN prev.status IS NULL AND cur.amount IS NOT NULL
                       THEN cur.amount
                     WHEN cur.status IS NULL AND prev.amount IS NOT NULL
                       THEN -prev.amount
                     ELSE NULL
                   END AS delta_amount,
                   CASE
                     WHEN prev.amount IS NOT NULL AND cur.amount IS NOT NULL
                          AND prev.amount <> 0
                       THEN round(
                           (cur.amount - prev.amount) * 100.0 / prev.amount, 2)
                     ELSE NULL
                   END AS delta_pct,
                   CASE
                     WHEN prev.status IS NULL THEN 'NEW'
                     WHEN cur.status IS NULL THEN 'MISSING'
                     WHEN prev.amount IS NOT NULL AND cur.amount IS NOT NULL
                          AND cur.amount > prev.amount THEN 'UP'
                     WHEN prev.amount IS NOT NULL AND cur.amount IS NOT NULL
                          AND cur.amount < prev.amount THEN 'DOWN'
                     WHEN prev.amount IS NOT NULL AND cur.amount IS NOT NULL THEN 'SAME'
                     ELSE 'UNAVAILABLE'
                   END AS change_type,
                   (prev.amount IS NOT NULL AND cur.amount IS NOT NULL) AS matched
            FROM public.customers c
            LEFT JOIN cur  ON cur.customer_id = c.id
            LEFT JOIN prev ON prev.customer_id = c.id
            WHERE c.id_pelanggan = ANY(p_idpels)
              AND (cur.customer_id IS NOT NULL OR prev.customer_id IS NOT NULL)
              AND (
                  v_all
                  OR (v_role = 'ADMIN' AND v_admin_scope IS NOT NULL
                      AND coalesce(c.ulp_id, v_legacy_ulp) = v_admin_scope)
                  OR (v_role = 'SUPERVISOR'
                      AND coalesce(c.ulp_id, v_legacy_ulp) = v_ulp)
                  OR (v_role = 'BILLER'
                      AND lower(btrim(c.biller_id)) = lower(btrim(v_biller))
                      AND NOT public.is_shared_supervisor_rbm(c.rbm_code))
              )
        )
        SELECT jsonb_agg(to_jsonb(rows.*)) FROM rows
    ), '[]'::jsonb);
END;
$$;

COMMENT ON FUNCTION public.app_billing_comparison_lookup(text, text, text[])
    IS 'Lookup RPTAG dua periode untuk kartu pelanggan, scope role/biller/ULP, read-only. phase_112.';

REVOKE ALL ON FUNCTION public.app_billing_comparison_lookup(text, text, text[])
    FROM public, anon;
GRANT EXECUTE ON FUNCTION public.app_billing_comparison_lookup(text, text, text[])
    TO authenticated, service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
