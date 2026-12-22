-- ============================================================================
-- PHASE 60 (REVISI) — SALDO DASHBOARD = SUM(RPTAG) — kolom RPTAG pada RPC agregat
-- ============================================================================
-- ATURAN (perbaikan tunggal yang diminta):
--   Saldo Dashboard = SUM(billings.amount) WHERE status='UNPAID'  ← RPTAG SAJA
--   BUKAN SUM(billings.total_amount) — total_amount memuat denda (nominal
--   customer-facing) dan tidak boleh dipakai sebagai dasar saldo dashboard.
--
-- MENGAPA REVISI: CREATE OR REPLACE TIDAK BISA menambah kolom RETURNS TABLE
-- (mengubah return type) — PostgreSQL menolak dengan error "cannot change
-- return type of existing function", sehingga versi pertama file ini tidak
-- pernah aktif di server. Solusi standar: DROP FUNCTION IF EXISTS + CREATE.
--   * get_billing_daily_trend : return type berubah (kolom *rptag ditambah)
--     → WAJIB DROP + CREATE. Signature parameter tetap (timestamptz, timestamptz),
--       tidak membuat overload; kolom lama tidak berubah urutan (kompatibel).
--   * get_operational_dashboard_stats : return type TIDAK berubah (19 kolom sama)
--     → cukup CREATE OR REPLACE; body direplikasi PERSIS dari definisi live
--       (phase_41_fix_admin_dashboard_customer_scope), hanya ekspresi SUM
--       total_amount → amount.
--
-- TIDAK ADA perubahan tabel/kolom/RLS/data. Idempoten: aman dijalankan berulang.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) get_billing_daily_trend — DROP + CREATE (kolom rptag = SUM(amount) per hari)
--    Body identik dengan phase_52 (waktu inquiry = COALESCE(synced_at, created_at),
--    filter periode dari rentang tanggal) + 6 kolom rptag di akhir.
-- ----------------------------------------------------------------------------
DROP FUNCTION IF EXISTS public.get_billing_daily_trend(timestamptz, timestamptz);

CREATE FUNCTION public.get_billing_daily_trend(
    p_start_date TIMESTAMPTZ,
    p_end_date TIMESTAMPTZ
)
RETURNS TABLE (
    date_val DATE,
    total_amount NUMERIC,
    customer_count BIGINT,
    paid_amount NUMERIC,
    unpaid_amount NUMERIC,
    preventive_amount NUMERIC,
    corrective_amount NUMERIC,
    intersection_amount NUMERIC,
    -- === RPTAG (SUM(amount)) — dasar SALDO DASHBOARD, tanpa denda/admin ===
    total_rptag NUMERIC,
    paid_rptag NUMERIC,
    unpaid_rptag NUMERIC,
    preventive_rptag NUMERIC,
    corrective_rptag NUMERIC,
    intersection_rptag NUMERIC
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    WITH params AS (
        SELECT to_char(p_start_date AT TIME ZONE 'Asia/Jakarta','YYYYMM') AS p_from,
               to_char(p_end_date   AT TIME ZONE 'Asia/Jakarta','YYYYMM') AS p_to
    ),
    scoped AS (
        SELECT b.*, COALESCE(b.synced_at, b.created_at) AS inquiry_at
        FROM public.billings b, params
        WHERE b.period >= params.p_from AND b.period <= params.p_to
          AND COALESCE(b.synced_at, b.created_at) >= p_start_date
          AND COALESCE(b.synced_at, b.created_at) <= p_end_date
    )
    SELECT
        DATE(inquiry_at) AS date_val,
        COALESCE(SUM(total_amount), 0) AS total_amount,
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) AS customer_count,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'PAID'), 0) AS paid_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'UNPAID'), 0) AS unpaid_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'PREVENTIF'), 0) AS preventive_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'KOREKTIF'), 0) AS corrective_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'IRISAN'), 0) AS intersection_amount,
        -- RPTAG = kolom amount langsung (saldo dashboard, tanpa denda/admin)
        COALESCE(SUM(amount), 0) AS total_rptag,
        COALESCE(SUM(amount) FILTER (WHERE status = 'PAID'), 0) AS paid_rptag,
        COALESCE(SUM(amount) FILTER (WHERE status = 'UNPAID'), 0) AS unpaid_rptag,
        COALESCE(SUM(amount) FILTER (WHERE category = 'PREVENTIF'), 0) AS preventive_rptag,
        COALESCE(SUM(amount) FILTER (WHERE category = 'KOREKTIF'), 0) AS corrective_rptag,
        COALESCE(SUM(amount) FILTER (WHERE category = 'IRISAN'), 0) AS intersection_rptag
    FROM scoped
    GROUP BY DATE(inquiry_at)
    ORDER BY DATE(inquiry_at) ASC;
$$;

-- Kembalikan hak eksekusi (CREATE FUNCTION baru meng-grant ke PUBLIC sesuai default;
-- diperjelas eksplisit agar anon/authenticated sama seperti kondisi sebelumnya).
GRANT EXECUTE ON FUNCTION public.get_billing_daily_trend(timestamptz, timestamptz) TO anon, authenticated;

-- ----------------------------------------------------------------------------
-- 2) get_operational_dashboard_stats — nominal KPI = SUM(RPTAG)
--    Return type TIDAK berubah → CREATE OR REPLACE sah.
--    Body = phase_41_fix_admin_dashboard_customer_scope (definisi live) dengan
--    satu-satunya perubahan: SUM(total_amount) → SUM(amount) pada nominal,
--    dan collection_rate berbasis amount.
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_operational_dashboard_stats()
RETURNS TABLE(
  total_customers BIGINT,
  paid_customers BIGINT,
  unpaid_customers BIGINT,
  total_amount NUMERIC,
  paid_amount NUMERIC,
  unpaid_amount NUMERIC,
  collection_rate NUMERIC,
  preventif_count BIGINT,
  preventif_amount NUMERIC,
  preventif_paid NUMERIC,
  korektif_count BIGINT,
  korektif_amount NUMERIC,
  korektif_paid NUMERIC,
  irisan_count BIGINT,
  irisan_amount NUMERIC,
  irisan_paid NUMERIC,
  visit_count BIGINT,
  pdil_count BIGINT,
  pending_pdil_count BIGINT
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
WITH me AS (
  SELECT p.role::text AS role,
         COALESCE(NULLIF(TRIM(p.biller_id),''), NULLIF(TRIM(p.username),'')) AS biller_id,
         p.ulp_id
  FROM public.profiles p
  WHERE p.id = auth.uid()
    AND p.active = true
  LIMIT 1
),
customer_scope AS (
  SELECT c.id, c.id_pelanggan
  FROM public.customers c
  CROSS JOIN me
  WHERE me.role = 'ADMIN'
     OR (me.role = 'SUPERVISOR' AND c.ulp_id = me.ulp_id)
     OR (me.role = 'BILLER' AND LOWER(TRIM(c.biller_id)) = LOWER(TRIM(me.biller_id)))
),
scoped AS (
  SELECT b.*
  FROM public.billings b
  JOIN customer_scope cs ON cs.id = b.customer_id
),
visit_scope AS (
  SELECT fv.*
  FROM public.field_visits fv
  CROSS JOIN me
  WHERE me.role = 'ADMIN'
     OR (me.role = 'SUPERVISOR' AND fv.ulp_id = me.ulp_id)
     OR (me.role = 'BILLER' AND LOWER(TRIM(fv.biller_id)) = LOWER(TRIM(me.biller_id)))
),
pdil_scope AS (
  SELECT pr.id, pr.status
  FROM public.pdil_records pr
  JOIN customer_scope cs
    ON cs.id_pelanggan = pr.id_pelanggan
    OR cs.id::text = pr.id_pelanggan
)
SELECT
  (SELECT COUNT(*) FROM customer_scope),
  COUNT(DISTINCT customer_id) FILTER (WHERE status='PAID'),
  COUNT(DISTINCT customer_id) FILTER (WHERE status='UNPAID'),
  -- === SALDO/KPI NOMINAL = RPTAG (kolom amount) — tanpa denda/admin ===
  COALESCE(SUM(amount),0),
  COALESCE(SUM(amount) FILTER (WHERE status='PAID'),0),
  COALESCE(SUM(amount) FILTER (WHERE status='UNPAID'),0),
  CASE WHEN COALESCE(SUM(amount),0) > 0
       THEN ROUND(SUM(amount) FILTER (WHERE status='PAID') / SUM(amount) * 100, 2)
       ELSE 0 END,
  COUNT(*) FILTER (WHERE category='PREVENTIF'),
  COALESCE(SUM(amount) FILTER (WHERE category='PREVENTIF'),0),
  COALESCE(SUM(amount) FILTER (WHERE category='PREVENTIF' AND status='PAID'),0),
  COUNT(*) FILTER (WHERE category='KOREKTIF'),
  COALESCE(SUM(amount) FILTER (WHERE category='KOREKTIF'),0),
  COALESCE(SUM(amount) FILTER (WHERE category='KOREKTIF' AND status='PAID'),0),
  COUNT(*) FILTER (WHERE category='IRISAN'),
  COALESCE(SUM(amount) FILTER (WHERE category='IRISAN'),0),
  COALESCE(SUM(amount) FILTER (WHERE category='IRISAN' AND status='PAID'),0),
  (SELECT COUNT(*) FROM visit_scope),
  (SELECT COUNT(*) FROM pdil_scope),
  (SELECT COUNT(*) FROM pdil_scope WHERE status='PENDING')
FROM scoped;

GRANT EXECUTE ON FUNCTION public.get_operational_dashboard_stats() TO authenticated;

-- ----------------------------------------------------------------------------
-- 3) Verifikasi (jalankan manual setelah deploy)
-- ----------------------------------------------------------------------------
-- SELECT unpaid_rptag, unpaid_amount FROM public.get_billing_daily_trend(
--     date_trunc('month', now() AT TIME ZONE 'Asia/Jakarta') AT TIME ZONE 'Asia/Jakarta',
--     now())
-- ORDER BY date_val DESC LIMIT 3;
-- Ekspektasi: unpaid_rptag = saldo dashboard (SUM RPTAG UNPAID);
--             unpaid_amount lebih besar (memuat denda) — bukan lagi dasar saldo.
--
-- SELECT unpaid_amount FROM public.get_operational_dashboard_stats();
-- Ekspektasi: = SUM(billings.amount) UNPAID pada scope role — sama dengan kartu saldo.
--
-- Deteksi versi (harus mengembalikan definisi dengan kata 'total_rptag'):
--   SELECT prosrc FROM pg_proc WHERE proname='get_billing_daily_trend';
-- ============================================================================
