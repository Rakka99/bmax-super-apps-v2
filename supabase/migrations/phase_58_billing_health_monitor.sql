-- ============================================================================
-- PHASE 58 — LAMPU INDIKATOR KESEHATAN DATA SINKRONISASI BILLINGS
-- ============================================================================
-- TUJUAN:
--   Mencatat SETIAP HARI sisa baris billings dengan komponen tidak konsisten
--   (pola tertukar kasus IDPEL 535110964641: admin proporsional ~6-8%, bukan
--   flat PPOB), sebagai lampu lalu lintas kualitas data:
--     OK        = tidak ada pola korup sama sekali
--     PERHATIAN = ada pola lemah (flat-100 proporsional / admin kosong)
--     ALARM     = ada pola korup khas fabrikasi (admin ~6/7/8% non-flat)
--
-- FAKTA SKEMA: total_amount = kolom GENERATED, jadi "total != amount+admin+
--   penalty" mustahil terjadi; yang dipantau adalah pola (amount, admin_bank).
--
-- ISI:
--   1. public.billing_health_log        — tabel log ops (bukan tabel aplikasi)
--   2. log_billing_health_daily()       — catat 1 baris metrik + tampilkan hasil
--   3. v_billing_health_latest          — LAMPU: entri terakhir + hitungan live
--   4. v_billing_health_history         — tren 30 pencatatan terakhir
--   5. v_billing_health_by_period       — rincian pelanggar per periode (live)
--   6. pg_cron (OPSILONAL)              — jadwal otomatis 05:00 WIB
--   7. REVOKE                           — log tidak diekspos ke API aplikasi
--
-- CARA PAKAI (manual):
--   SELECT public.log_billing_health_daily();   -- catat + lihat status kini
--   SELECT * FROM v_billing_health_latest;      -- lampu kapan saja
--   SELECT * FROM v_billing_health_history;     -- lihat tren
-- ============================================================================

-- ============================================================================
-- 1. TABEL LOG OPS
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.billing_health_log (
  id                   bigserial PRIMARY KEY,
  checked_at           timestamptz NOT NULL DEFAULT timezone('utc', now()),
  status               text        NOT NULL,
  total_rows           bigint      NOT NULL,
  swapped_strong       bigint      NOT NULL,   -- korup khas (non-flat, ~6/7/8%)
  swapped_flat100      bigint      NOT NULL,   -- proporsional tapi kelipatan 100
  admin_missing        bigint      NOT NULL,   -- amount>0 tapi admin kosong
  unpaid_rows          bigint      NOT NULL,
  saldo_rptag_unpaid   numeric     NOT NULL,   -- SUM(amount) UNPAID (basis saldo app)
  nominal_total_unpaid numeric     NOT NULL,   -- SUM(total_amount) UNPAID
  worst_period         text,                   -- periode dgn pelanggar terbanyak
  note                 text
);

-- ============================================================================
-- 2. FUNGSI PENCATAT HARIAN
-- ============================================================================
CREATE OR REPLACE FUNCTION public.log_billing_health_daily()
RETURNS TABLE(
  status text, total_rows bigint, swapped_strong bigint,
  swapped_flat100 bigint, admin_missing bigint, unpaid_rows bigint,
  saldo_rptag_unpaid numeric, nominal_total_unpaid numeric, worst_period text
)
LANGUAGE plpgsql
AS $$
DECLARE
  v_total    bigint; v_strong bigint; v_flat bigint; v_missing bigint;
  v_unpaid_n bigint; v_saldo numeric; v_nominal numeric; v_period text; v_status text;
BEGIN
  SELECT COUNT(*) INTO v_total FROM billings WHERE customer_id IS NOT NULL;

  -- Korup khas: admin ≈ 6/7/8% x amount (toleransi ketat) DAN bukan kelipatan 100
  SELECT COUNT(*) INTO v_strong
  FROM billings
  WHERE amount > 0 AND admin_bank > 0 AND (admin_bank % 100) <> 0
    AND LEAST(ABS(admin_bank - ROUND(amount * 0.08)),
              ABS(admin_bank - ROUND(amount * 0.07)),
              ABS(admin_bank - ROUND(amount * 0.06)))
        <= GREATEST(2, ROUND(amount * 0.001));

  -- Pola lemah: proporsional (5.5-8.5%) tapi flat kelipatan 100
  SELECT COUNT(*) INTO v_flat
  FROM billings
  WHERE amount > 0 AND admin_bank > 0 AND (admin_bank % 100) = 0
    AND (admin_bank::numeric / amount) BETWEEN 0.055 AND 0.085;

  -- Admin hilang
  SELECT COUNT(*) INTO v_missing
  FROM billings WHERE amount > 0 AND COALESCE(admin_bank, 0) = 0;

  -- alias b: hindari ambiguitas kolom vs parameter OUT (plpgsql variable_conflict)
  SELECT COUNT(*), COALESCE(SUM(b.amount), 0), COALESCE(SUM(b.total_amount), 0)
    INTO v_unpaid_n, v_saldo, v_nominal
  FROM billings b WHERE b.status = 'UNPAID';

  SELECT b.period INTO v_period
  FROM billings b
  WHERE b.amount > 0 AND b.admin_bank > 0 AND (b.admin_bank % 100) <> 0
    AND LEAST(ABS(b.admin_bank - ROUND(b.amount * 0.08)),
              ABS(b.admin_bank - ROUND(b.amount * 0.07)),
              ABS(b.admin_bank - ROUND(b.amount * 0.06)))
        <= GREATEST(2, ROUND(b.amount * 0.001))
  GROUP BY b.period
  ORDER BY COUNT(*) DESC
  LIMIT 1;

  v_status := CASE
    WHEN v_strong  > 0 THEN 'ALARM'
    WHEN v_flat > 0 OR v_missing > 0 THEN 'PERHATIAN'
    ELSE 'OK'
  END;

  INSERT INTO billing_health_log
    (status, total_rows, swapped_strong, swapped_flat100, admin_missing,
     unpaid_rows, saldo_rptag_unpaid, nominal_total_unpaid, worst_period)
  VALUES
    (v_status, v_total, v_strong, v_flat, v_missing,
     v_unpaid_n, v_saldo, v_nominal, v_period);

  -- Housekeeping: simpan maksimal 180 hari
  DELETE FROM billing_health_log
  WHERE checked_at < timezone('utc', now()) - interval '180 days';

  RETURN QUERY SELECT v_status, v_total, v_strong, v_flat, v_missing,
                      v_unpaid_n, v_saldo, v_nominal, v_period;
END;
$$;

-- ============================================================================
-- 3. LAMPU: TERKINI (log terakhir + hitungan live berdampingan)
-- ============================================================================
CREATE OR REPLACE VIEW public.v_billing_health_latest AS
SELECT
  l.checked_at,
  l.status                                   AS status_saat_dilog,
  l.swapped_strong, l.swapped_flat100, l.admin_missing,
  l.worst_period,
  -- hitungan LIVE sekarang (untuk melihat apakah sudah turun setelah repair)
  (SELECT COUNT(*) FROM billings b
    WHERE b.amount > 0 AND b.admin_bank > 0 AND (b.admin_bank % 100) <> 0
      AND LEAST(ABS(b.admin_bank - ROUND(b.amount * 0.08)),
                ABS(b.admin_bank - ROUND(b.amount * 0.07)),
                ABS(b.admin_bank - ROUND(b.amount * 0.06)))
          <= GREATEST(2, ROUND(b.amount * 0.001)))            AS live_swapped_strong,
  (SELECT COUNT(*) FROM billings b
    WHERE b.amount > 0 AND b.admin_bank > 0 AND (b.admin_bank % 100) = 0
      AND (b.admin_bank::numeric / b.amount) BETWEEN 0.055 AND 0.085)
                                                              AS live_swapped_flat100,
  (SELECT COUNT(*) FROM billings b
    WHERE b.amount > 0 AND COALESCE(b.admin_bank, 0) = 0)     AS live_admin_missing,
  CASE
    WHEN (SELECT COUNT(*) FROM billings b
            WHERE b.amount > 0 AND b.admin_bank > 0 AND (b.admin_bank % 100) <> 0
              AND LEAST(ABS(b.admin_bank - ROUND(b.amount * 0.08)),
                        ABS(b.admin_bank - ROUND(b.amount * 0.07)),
                        ABS(b.admin_bank - ROUND(b.amount * 0.06)))
                    <= GREATEST(2, ROUND(b.amount * 0.001))) > 0 THEN 'ALARM'
    WHEN (SELECT COUNT(*) FROM billings b
            WHERE b.amount > 0 AND b.admin_bank > 0 AND (b.admin_bank % 100) = 0
              AND (b.admin_bank::numeric / b.amount) BETWEEN 0.055 AND 0.085) > 0
      OR (SELECT COUNT(*) FROM billings b
            WHERE b.amount > 0 AND COALESCE(b.admin_bank, 0) = 0) > 0 THEN 'PERHATIAN'
    ELSE 'OK'
  END                                                         AS live_status;

-- ============================================================================
-- 4. TREN: 30 pencatatan terakhir
-- ============================================================================
CREATE OR REPLACE VIEW public.v_billing_health_history AS
SELECT checked_at, status, total_rows, swapped_strong, swapped_flat100,
       admin_missing, unpaid_rows, saldo_rptag_unpaid, nominal_total_unpaid,
       worst_period
FROM billing_health_log
ORDER BY checked_at DESC
LIMIT 30;

-- ============================================================================
-- 5. RINCIAN PELANGGAR PER PERIODE (live)
-- ============================================================================
CREATE OR REPLACE VIEW public.v_billing_health_by_period AS
SELECT b.period,
       COUNT(*) FILTER (
         WHERE b.admin_bank > 0 AND (b.admin_bank % 100) <> 0
           AND LEAST(ABS(b.admin_bank - ROUND(b.amount * 0.08)),
                     ABS(b.admin_bank - ROUND(b.amount * 0.07)),
                     ABS(b.admin_bank - ROUND(b.amount * 0.06)))
               <= GREATEST(2, ROUND(b.amount * 0.001)))            AS korup_khas,
       COUNT(*) FILTER (
         WHERE b.admin_bank > 0 AND (b.admin_bank % 100) = 0
           AND (b.admin_bank::numeric / b.amount) BETWEEN 0.055 AND 0.085)
                                                                    AS flat100_proporsional,
       COUNT(*) FILTER (WHERE COALESCE(b.admin_bank, 0) = 0)        AS admin_kosong,
       SUM(b.total_amount) FILTER (
         WHERE b.admin_bank > 0 AND (b.admin_bank % 100) <> 0
           AND LEAST(ABS(b.admin_bank - ROUND(b.amount * 0.08)),
                     ABS(b.admin_bank - ROUND(b.amount * 0.07)),
                     ABS(b.admin_bank - ROUND(b.amount * 0.06)))
               <= GREATEST(2, ROUND(b.amount * 0.001)))            AS nilai_rptag_tertimpa
FROM billings b
WHERE b.customer_id IS NOT NULL AND b.amount > 0
GROUP BY b.period
ORDER BY korup_khas DESC, b.period;

-- ============================================================================
-- 6. JADWAL OTOMATIS (OPSILONAL — butuh pg_cron aktif di project)
-- ============================================================================
-- Aktifkan di Dashboard > Database > Extensions: pg_cron, lalu:
--
-- SELECT cron.schedule(
--   'billing-health-daily',
--   '0 22 * * *',                        -- 22:00 UTC = 05:00 WIB
--   $$SELECT public.log_billing_health_daily();$$
-- );
--
-- Lihat jadwal/hasil: SELECT * FROM cron.job; SELECT * FROM cron.job_run_details ORDER BY end_time DESC LIMIT 7;
-- Hentikan: SELECT cron.unschedule('billing-health-daily');

-- ============================================================================
-- 7. JANGAN EKSPOR LOG KE API APLIKASI (hanya untuk SQL Editor/dashboard)
-- ============================================================================
REVOKE ALL ON public.billing_health_log FROM anon, authenticated;
REVOKE ALL ON public.v_billing_health_latest FROM anon, authenticated;
REVOKE ALL ON public.v_billing_health_history FROM anon, authenticated;
REVOKE ALL ON public.v_billing_health_by_period FROM anon, authenticated;

-- ============================================================================
-- PENCATATAN PERTAMA — jalankan sekali setelah file ini:
-- ============================================================================
-- SELECT public.log_billing_health_daily();
