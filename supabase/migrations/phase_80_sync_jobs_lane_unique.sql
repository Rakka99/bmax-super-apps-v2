-- ============================================================================
-- PHASE 80 — PER-LANE PITU SYNC JOB UNIQUENESS
--
-- The edge engine runs independent PITU lanes (53511 Sumedang Kota and 53517
-- Tanjung Sari), each with its own priority list, cursor and RUNNING gate.
-- The old index was global for a period:
--
--   (job_type, period) WHERE job_type='PITU_PLN_STATUS' AND status='RUNNING'
--
-- so a 53517 job blocked the 53511 lane (and vice versa) with a duplicate-key
-- error even though the engine's in-process gate compares lanes.
--
-- This migration makes the database constraint match the engine: one RUNNING
-- PITU status job per period and lane. Lanes without metadata.ulp are 53511;
-- 53517 jobs carry metadata.ulp = "53517". A biller-scoped request remains in
-- the 53511 lane and therefore cannot run beside another 53511 job.
-- ============================================================================

BEGIN;

DROP INDEX IF EXISTS public.uq_pitu_pln_status_running;

CREATE UNIQUE INDEX uq_pitu_pln_status_running
  ON public.sync_jobs (
    job_type,
    period,
    COALESCE(metadata->>'ulp', '53511')
  )
  WHERE job_type = 'PITU_PLN_STATUS'
    AND status = 'RUNNING';

COMMIT;
