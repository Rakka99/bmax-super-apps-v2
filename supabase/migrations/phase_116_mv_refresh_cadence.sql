-- ============================================================================
-- PHASE 116 — CADENCE REFRESH MATERIALIZED VIEW (2026-12-14)
-- ----------------------------------------------------------------------------
-- Latar:
--   Audit VPS menunjukkan refresh-customer-search-mv berjalan setiap 2 menit
--   dengan mean ~7,6 detik (15.955 panggilan) dan refresh-biller-ranking-mv
--   setiap 2 menit dengan mean ~0,47 detik. Ini beban CPU/IO rutin yang besar.
--
-- Perubahan:
--   * refresh-customer-search-mv : */2 -> */5 menit
--   * refresh-biller-ranking-mv  : */2 -> */5 menit
--
-- Freshness data pencarian/ranking menjadi maksimal 5 menit. Tidak ada
-- perubahan data billing/audit/pelanggan.
-- Jalankan sebagai supabase_admin (owner cron).
-- ============================================================================

BEGIN;

DO $$
DECLARE
  j record;
BEGIN
  IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_cron') THEN
    FOR j IN
      SELECT jobid, jobname
      FROM cron.job
      WHERE jobname IN ('refresh-customer-search-mv', 'refresh-biller-ranking-mv')
    LOOP
      PERFORM cron.alter_job(j.jobid, '*/5 * * * *');
    END LOOP;
  END IF;
END $$;

SELECT jobid, jobname, schedule, active
FROM cron.job
WHERE jobname IN ('refresh-customer-search-mv', 'refresh-biller-ranking-mv')
ORDER BY jobid;

COMMIT;
