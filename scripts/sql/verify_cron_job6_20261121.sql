-- ============================================================================
-- verify_cron_job6_20261121.sql
-- Jalankan setelah cron job 6 `pln-corrective-priority-daily` (20 18 * * *)
-- berjalan pada 2026-11-21 18:20 UTC / 2026-11-22 01:20 WIB.
--
-- Tujuan:
--   1) Memastikan run terbaru sukses (bukan IRISAN_CARRY penalty is immutable).
--   2) Memastikan tidak ada double-count baru.
--   3) Memastikan invarian amount + penalty = provider_amount tetap 0 selisih.
--   4) Memastikan IRISAN_CARRY tetap penalty 0.
-- ============================================================================

\pset pager off

SELECT now() AS checked_at;

-- 1. Status run terbaru job 6.
SELECT jobid, status, return_message,
       start_time::timestamp(0) AS started_at,
       end_time::timestamp(0) AS ended_at
FROM cron.job_run_details
WHERE jobid = 6
ORDER BY start_time DESC
LIMIT 3;

-- 2. Double-count baru: provider_amount = amount dan penalty > 0.
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
SELECT count(*) AS double_count
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND b.period IN ('202608','202609','202610','202611')
  AND b.irisan_kind NOT IN ('IRISAN_CARRY','IRISAN_REVIEW')
  AND a.provider_amount = b.amount
  AND b.penalty > 0;

-- 3. Invarian per periode.
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
SELECT b.period,
       count(*) FILTER (WHERE a.provider_amount IS NOT NULL) AS with_provider,
       count(*) FILTER (WHERE a.provider_amount = b.amount + b.penalty) AS ok,
       count(*) FILTER (WHERE a.provider_amount IS NOT NULL AND a.provider_amount <> b.amount + b.penalty) AS diff
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND b.period IN ('202608','202609','202610','202611')
  AND b.irisan_kind NOT IN ('IRISAN_CARRY','IRISAN_REVIEW')
GROUP BY 1 ORDER BY 1;

-- 4. IRISAN_CARRY tidak boleh mendapat penalty.
SELECT count(*) AS carry_penalty_nonzero
FROM public.billings
WHERE status = 'UNPAID'
  AND period = '202611'
  AND irisan_kind = 'IRISAN_CARRY'
  AND penalty <> 0;

-- 5. Baris yang berubah setelah run terbaru (sesuaikan timestamp bila perlu).
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
SELECT count(*) AS rows_changed_after_run,
       count(*) FILTER (WHERE a.provider_amount = b.amount + b.penalty) AS ok,
       count(*) FILTER (WHERE a.provider_amount IS NOT NULL AND a.provider_amount <> b.amount + b.penalty) AS diff
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND b.period IN ('202610','202611')
  AND b.irisan_kind NOT IN ('IRISAN_CARRY','IRISAN_REVIEW')
  AND b.updated_at >= timestamptz '2026-11-21 18:20:00+00';
