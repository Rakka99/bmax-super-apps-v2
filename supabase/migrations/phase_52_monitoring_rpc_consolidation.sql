-- ============================================================================================
-- PHASE 52 - MONITORING RPC CONSOLIDATION (OPTIONAL SERVER-SIDE COMPLETION)
-- --------------------------------------------------------------------------------------------
-- Status aplikasi tanpa file ini:
--   * Halaman Monitoring & Tren Tagihan SUDAH berjalan dengan data database nyata.
--     KPI diturunkan dari get_billing_daily_trend (agregat server-side) dan
--     get_operational_dashboard_stats; jumlah pelanggan per kategori diambil dari agregat
--     operasional yang sama. Tidak ada data yang diunduh baris-per-baris ke perangkat.
-- Mengapa file ini tetap disarankan:
--   1. get_billing_monitoring_summary di server masih memakai v_ulp_id uuid padahal
--      profiles.ulp_id / customers.ulp_id bertipe TEXT -> error "operator does not exist:
--      text = uuid" (HTTP 404 code 42883) pada SETIAP role, termasuk ADMIN. Aplikasi jadi harus
--      memakai jalur turunan untuk KPI.
--   2. get_billing_daily_trend masih memakai created_at saja sebagai waktu inquiry. Sesuai
--      spesifikasi monitoring, waktu inquiry adalah COALESCE(synced_at, created_at) supaya tren
--      mengikuti hasil sinkron/inquiry yang benar-benar berhasil.
--
-- Batasan yang dipatuhi:
--   * HANYA CREATE OR REPLACE FUNCTION. Tidak ada CREATE/ALTER/DROP TABLE, tidak ada kolom baru,
--     tidak ada perubahan tipe/constraint, tidak ada migration penghapus data.
--   * Signature dan kolom hasil kedua function TIDAK berubah, sehingga aplikasi versi lama
--     maupun baru tetap kompatibel.
--   * Idempoten: aman dijalankan berulang, dan aman dijalankan setelah phase_50/phase_51.
-- ============================================================================================

-- --------------------------------------------------------------------------------------------
-- 1. get_billing_monitoring_summary : perbaikan tipe scope ULP (uuid -> text)
-- --------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_billing_monitoring_summary(
  p_start_date timestamptz, p_end_date timestamptz,
  p_previous_start_date timestamptz, p_previous_end_date timestamptz
)
RETURNS TABLE(current_total numeric, previous_total numeric, difference numeric, percentage numeric, current_customers bigint, previous_customers bigint, customer_difference bigint, customer_percentage numeric, current_paid numeric, current_unpaid numeric, current_paid_customers bigint, current_unpaid_customers bigint, current_preventive numeric, previous_preventive numeric, preventive_difference numeric, preventive_percentage numeric, current_preventive_customers bigint, previous_preventive_customers bigint, preventive_customer_difference bigint, current_corrective numeric, previous_corrective numeric, corrective_difference numeric, corrective_percentage numeric, current_corrective_customers bigint, previous_corrective_customers bigint, corrective_customer_difference bigint, current_intersection numeric, previous_intersection numeric, intersection_difference numeric, intersection_percentage numeric, current_intersection_customers bigint, previous_intersection_customers bigint, intersection_customer_difference bigint)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
AS $$
DECLARE
  v_role text; v_biller_id text; v_ulp_id text;
  v_current_period text := to_char(p_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM');
  v_previous_period text := CASE WHEN p_previous_end_date IS NULL THEN NULL ELSE to_char(p_previous_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM') END;
  v_c_total numeric:=0; v_c_cust bigint:=0; v_c_paid numeric:=0; v_c_unpaid numeric:=0; v_c_paid_cust bigint:=0; v_c_unpaid_cust bigint:=0;
  v_c_prev numeric:=0; v_c_prev_cust bigint:=0; v_c_corr numeric:=0; v_c_corr_cust bigint:=0; v_c_iris numeric:=0; v_c_iris_cust bigint:=0;
  v_p_total numeric:=0; v_p_cust bigint:=0; v_p_prev numeric:=0; v_p_prev_cust bigint:=0; v_p_corr numeric:=0; v_p_corr_cust bigint:=0; v_p_iris numeric:=0; v_p_iris_cust bigint:=0;
BEGIN
  SELECT upper(coalesce(role::text,'')), coalesce(nullif(trim(biller_id),''),nullif(trim(username),'')), ulp_id
  INTO v_role,v_biller_id,v_ulp_id FROM public.profiles
  WHERE id=auth.uid() AND active=true LIMIT 1;
  IF v_role NOT IN ('ADMIN','SUPERVISOR','MANAGER','BILLER') THEN RAISE EXCEPTION 'FORBIDDEN'; END IF;

  WITH scoped AS (
    SELECT b.* FROM public.billings b JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at)>=p_start_date AND COALESCE(b.synced_at,b.created_at)<=p_end_date
      AND (v_current_period IS NULL OR b.period=v_current_period)
      AND (v_role IN ('ADMIN','MANAGER') OR (v_role='SUPERVISOR' AND c.ulp_id=v_ulp_id) OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id))))
  )
  SELECT coalesce(sum(total_amount),0),count(distinct customer_id),coalesce(sum(total_amount) filter(where status='PAID'),0),coalesce(sum(total_amount) filter(where status='UNPAID'),0),count(distinct customer_id) filter(where status='PAID'),count(distinct customer_id) filter(where status='UNPAID'),coalesce(sum(total_amount) filter(where category='PREVENTIF'),0),count(distinct customer_id) filter(where category='PREVENTIF'),coalesce(sum(total_amount) filter(where category='KOREKTIF'),0),count(distinct customer_id) filter(where category='KOREKTIF'),coalesce(sum(total_amount) filter(where category='IRISAN'),0),count(distinct customer_id) filter(where category='IRISAN')
  INTO v_c_total,v_c_cust,v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust,v_c_prev,v_c_prev_cust,v_c_corr,v_c_corr_cust,v_c_iris,v_c_iris_cust FROM scoped;

  WITH scoped AS (
    SELECT b.* FROM public.billings b JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at)>=p_previous_start_date AND COALESCE(b.synced_at,b.created_at)<=p_previous_end_date
      AND (v_previous_period IS NULL OR b.period=v_previous_period)
      AND (v_role IN ('ADMIN','MANAGER') OR (v_role='SUPERVISOR' AND c.ulp_id=v_ulp_id) OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id))))
  )
  SELECT coalesce(sum(total_amount),0),count(distinct customer_id),coalesce(sum(total_amount) filter(where category='PREVENTIF'),0),count(distinct customer_id) filter(where category='PREVENTIF'),coalesce(sum(total_amount) filter(where category='KOREKTIF'),0),count(distinct customer_id) filter(where category='KOREKTIF'),coalesce(sum(total_amount) filter(where category='IRISAN'),0),count(distinct customer_id) filter(where category='IRISAN')
  INTO v_p_total,v_p_cust,v_p_prev,v_p_prev_cust,v_p_corr,v_p_corr_cust,v_p_iris,v_p_iris_cust FROM scoped;

  RETURN QUERY SELECT v_c_total,v_p_total,v_c_total-v_p_total,CASE WHEN v_p_total>0 THEN ((v_c_total-v_p_total)/v_p_total)*100 ELSE 0 END, v_c_cust,v_p_cust,v_c_cust-v_p_cust,CASE WHEN v_p_cust>0 THEN ((v_c_cust-v_p_cust)::numeric/v_p_cust)*100 ELSE 0 END, v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust, v_c_prev,v_p_prev,v_c_prev-v_p_prev,CASE WHEN v_p_prev>0 THEN ((v_c_prev-v_p_prev)/v_p_prev)*100 ELSE 0 END,v_c_prev_cust,v_p_prev_cust,v_c_prev_cust-v_p_prev_cust, v_c_corr,v_p_corr,v_c_corr-v_p_corr,CASE WHEN v_p_corr>0 THEN ((v_c_corr-v_p_corr)/v_p_corr)*100 ELSE 0 END,v_c_corr_cust,v_p_corr_cust,v_c_corr_cust-v_p_corr_cust, v_c_iris,v_p_iris,v_c_iris-v_p_iris,CASE WHEN v_p_iris>0 THEN ((v_c_iris-v_p_iris)/v_p_iris)*100 ELSE 0 END,v_c_iris_cust,v_p_iris_cust,v_c_iris_cust-v_p_iris_cust;
END; $$;

-- --------------------------------------------------------------------------------------------
-- 2. get_billing_daily_trend : waktu inquiry = COALESCE(synced_at, created_at)
--    Filter periode diturunkan dari rentang tanggal yang dikirim aplikasi (bukan hardcode),
--    sehingga predicate periode bisa dipakai lebih dulu dan agregasi tidak memindai seluruh
--    tabel. Kolom hasil dan signature tidak berubah.
-- --------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_billing_daily_trend(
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
    intersection_amount NUMERIC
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
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'IRISAN'), 0) AS intersection_amount
    FROM scoped
    GROUP BY DATE(inquiry_at)
    ORDER BY DATE(inquiry_at) ASC;
$$;
