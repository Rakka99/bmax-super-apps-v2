-- =============================================================================
-- phase_111: PERBANDINGAN TAGIHAN BULAN LALU vs BULAN BERJALAN
-- =============================================================================
-- Tujuan:
--   * Menyediakan SATU sumber baca untuk perbandingan tagihan dua periode:
--     jumlah RPTAG (billings.amount), selisih rupiah, persentase per pelanggan,
--     serta rangkuman naik/turun/baru/hilang untuk dashboard Android.
--   * Hanya membaca `billings` + `customers`. Tidak ada DDL tabel, tidak ada
--     penulisan data, dan tidak ada perubahan status/kategori.
--
-- Keamanan:
--   * SECURITY DEFINER + scope eksplisit dari profil pemanggil (role/biller/ULP),
--     meniru policy `billings_select_scoped` dan `customers_select_scoped`. Cara ini
--     dipakai karena RLS per baris pada dua periode (175 ribu baris untuk ADMIN)
--     melewati statement timeout PostgREST; scope tetap dibatasi di dalam fungsi.
--   * service_role / superuser (psql) = seluruh baris; role tak dikenal = kosong.
--   * GRANT hanya untuk authenticated/service_role; anon ditolak.
--
-- Kontrak nominal:
--   * RPTAG = billings.amount (kolom yang sama dengan saldo dashboard).
--   * total_amount TIDAK dipakai karena kolom generated itu = amount + admin
--     dan tidak memuat denda; perbandingan harus memakai basis yang stabil.
--
-- Respons JSONB:
--   {
--     "period": "202612",
--     "previous_period": "202611",
--     "summary": {
--       "compared_customers": n, "matched_customers": n,
--       "previous_customers": n, "current_customers": n,
--       "previous_total": n, "current_total": n,
--       "delta_amount": n, "delta_pct": n,
--       "up_customers": n, "down_customers": n, "same_customers": n,
--       "unavailable_customers": n,
--       "new_customers": n, "missing_customers": n,
--       "up_amount": n, "down_amount": n
--     },
--     "items": [ { customer_id, id_pelanggan, nama, rbm_code, biller_id,
--                  prev_amount, prev_status, prev_category,
--                  cur_amount, cur_status, cur_category,
--                  delta_amount, delta_pct, change_type } ]
--   }
-- =============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.app_billing_period_comparison(
    p_period   text,
    p_previous text DEFAULT NULL,
    p_query    text DEFAULT '',
    p_limit    integer DEFAULT 200,
    p_offset   integer DEFAULT 0
) RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_prev        text;
    v_query       text := btrim(coalesce(p_query, ''));
    v_limit       integer := greatest(1, least(coalesce(p_limit, 200), 500));
    v_offset      integer := greatest(0, coalesce(p_offset, 0));
    v_role        text;
    v_biller      text;
    v_ulp         text;
    v_admin_scope text;
    v_legacy_ulp  text;
    v_jwt_role    text;
    v_all         boolean := false;
    v_result      jsonb;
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

    -- Scope eksplisit (pengganti RLS per baris; lihat catatan keamanan di atas).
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
    pairs AS (
        SELECT coalesce(cur.customer_id, prev.customer_id) AS customer_id,
               cur.amount   AS cur_amount,
               cur.status   AS cur_status,
               cur.category AS cur_category,
               prev.amount  AS prev_amount,
               prev.status  AS prev_status,
               prev.category AS prev_category,
               coalesce(cur.rbm_code, prev.rbm_code)   AS rbm_code,
               coalesce(cur.biller_id, prev.biller_id) AS biller_id
        FROM cur
        FULL JOIN prev ON prev.customer_id = cur.customer_id
    ),
    enriched AS (
        SELECT p.customer_id,
               coalesce(c.id_pelanggan, '') AS id_pelanggan,
               coalesce(c.nama, '')         AS nama,
               p.rbm_code,
               p.biller_id,
               p.prev_amount,
               p.prev_status,
               p.prev_category,
               p.cur_amount,
               p.cur_status,
               p.cur_category,
               -- Dua-duanya bernominal = perbandingan sah. Bila salah satu NULL
               -- (nominal belum tersedia), selisih TIDAK dikarang sebagai nol.
               CASE
                 WHEN p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL
                   THEN p.cur_amount - p.prev_amount
                 WHEN p.prev_status IS NOT NULL AND p.cur_status IS NOT NULL
                   THEN NULL
                 WHEN p.prev_status IS NULL AND p.cur_amount IS NOT NULL
                   THEN p.cur_amount
                 WHEN p.cur_status IS NULL AND p.prev_amount IS NOT NULL
                   THEN -p.prev_amount
                 ELSE NULL
               END AS delta_amount,
               CASE
                 WHEN p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL
                      AND p.prev_amount <> 0
                   THEN round(
                       (p.cur_amount - p.prev_amount) * 100.0 / p.prev_amount, 2)
                 ELSE NULL
               END AS delta_pct,
               CASE
                 -- Kehadiran baris ditentukan oleh status (kolom NOT NULL di billings),
                 -- bukan oleh nominal yang boleh NULL saat nominal belum tersedia.
                 WHEN p.prev_status IS NULL THEN 'NEW'
                 WHEN p.cur_status IS NULL THEN 'MISSING'
                 WHEN p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL
                      AND p.cur_amount > p.prev_amount THEN 'UP'
                 WHEN p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL
                      AND p.cur_amount < p.prev_amount THEN 'DOWN'
                 WHEN p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL THEN 'SAME'
                 -- Baris ada di dua periode tetapi nominal salah satu belum tersedia.
                 ELSE 'UNAVAILABLE'
               END AS change_type,
               (p.prev_amount IS NOT NULL AND p.cur_amount IS NOT NULL) AS matched
        FROM pairs p
        LEFT JOIN public.customers c
          ON c.id = p.customer_id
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
    ),
    filtered AS (
        SELECT * FROM enriched e
        WHERE v_query = ''
           OR e.id_pelanggan ILIKE '%' || v_query || '%'
           OR e.nama ILIKE '%' || v_query || '%'
    ),
    agg AS (
        SELECT count(*)                                                            AS compared_customers,
               count(*) FILTER (WHERE matched)                                     AS matched_customers,
               count(*) FILTER (WHERE prev_status IS NOT NULL)                    AS previous_customers,
               count(*) FILTER (WHERE cur_status IS NOT NULL)                     AS current_customers,
               -- Total hanya dari pelanggan yang punya NOMINAL di KEDUA periode,
               -- sehingga persentase tidak dibandingkan dengan nol palsu.
               coalesce(sum(prev_amount) FILTER (WHERE matched), 0)                AS previous_total,
               coalesce(sum(cur_amount) FILTER (WHERE matched), 0)                 AS current_total,
               coalesce(sum(cur_amount) FILTER (WHERE matched), 0)
                 - coalesce(sum(prev_amount) FILTER (WHERE matched), 0)             AS delta_amount,
               coalesce(sum(prev_amount) FILTER (WHERE matched), 0)                AS matched_previous_total,
               coalesce(sum(cur_amount) FILTER (WHERE matched), 0)                 AS matched_current_total,
               round(
                   (coalesce(sum(cur_amount) FILTER (WHERE matched), 0)
                    - coalesce(sum(prev_amount) FILTER (WHERE matched), 0)) * 100.0
                   / nullif(coalesce(sum(prev_amount) FILTER (WHERE matched), 0), 0),
                   2
               )                                                                   AS delta_pct,
               count(*) FILTER (WHERE change_type = 'UP')                          AS up_customers,
               count(*) FILTER (WHERE change_type = 'DOWN')                        AS down_customers,
               count(*) FILTER (WHERE change_type = 'SAME')                        AS same_customers,
               count(*) FILTER (WHERE change_type = 'UNAVAILABLE')                 AS unavailable_customers,
               count(*) FILTER (WHERE change_type = 'NEW')                         AS new_customers,
               count(*) FILTER (WHERE change_type = 'MISSING')                     AS missing_customers,
               coalesce(sum(delta_amount) FILTER (WHERE matched AND delta_amount > 0), 0) AS up_amount,
               coalesce(sum(delta_amount) FILTER (WHERE matched AND delta_amount < 0), 0) AS down_amount
        FROM filtered
    ),
    page AS (
        SELECT * FROM filtered
        -- Pelanggan bernominal tidak tersedia diletakkan paling akhir agar halaman pertama
        -- benar-benar berisi kenaikan/penurunan terbesar yang bisa dihitung.
        ORDER BY (change_type = 'UNAVAILABLE') ASC,
                 (delta_amount IS NULL) ASC,
                 abs(delta_amount) DESC,
                 id_pelanggan ASC,
                 customer_id ASC
        LIMIT v_limit OFFSET v_offset
    )
    SELECT jsonb_build_object(
        'period', p_period,
        'previous_period', v_prev,
        'summary', to_jsonb(a.*),
        'items', coalesce(
            (SELECT jsonb_agg(to_jsonb(pg.*)) FROM page pg),
            '[]'::jsonb
        )
    )
    INTO v_result
    FROM agg a;

    RETURN v_result;
END;
$$;

COMMENT ON FUNCTION public.app_billing_period_comparison(text, text, text, integer, integer)
    IS 'Perbandingan RPTAG (billings.amount) dua periode, RLS-scoped, read-only. phase_111.';

REVOKE ALL ON FUNCTION public.app_billing_period_comparison(text, text, text, integer, integer)
    FROM public, anon;
GRANT EXECUTE ON FUNCTION public.app_billing_period_comparison(text, text, text, integer, integer)
    TO authenticated, service_role;

-- Segarkan schema cache PostgREST agar RPC langsung bisa dipanggil aplikasi.
NOTIFY pgrst, 'reload schema';

COMMIT;
