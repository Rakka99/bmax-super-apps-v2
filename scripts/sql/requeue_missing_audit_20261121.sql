-- ============================================================================
-- REQUEUE INQUIRY — 2026-11-21
-- Tujuan: baris KOREKTIF NORMAL 202611 yang belum punya provider_amount
--         dimasukkan/dikembalikan ke antrean retry PENDING agar engine
--         pln-status-engine melakukan inquiry ulang.
-- Aman: hanya menyentuh pitu_sync_retry_queue; tidak mengubah billings.
-- ============================================================================
\set ON_ERROR_STOP on

BEGIN;

-- Snapshot sasaran diambil sekali agar verifikasi tidak terpengaruh baris
-- baru yang terus di-insert worker selama transaksi berjalan.
CREATE TEMP TABLE _requeue_target ON COMMIT DROP AS
SELECT b.id AS billing_id, b.customer_id, c.id_pelanggan, b.biller_id, b.period
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN LATERAL (
  SELECT a.provider_amount, a.validation_status
  FROM public.pitu_inquiry_audit a
  WHERE a.idpel = c.id_pelanggan AND a.period = b.period
  ORDER BY a.last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
WHERE b.period = '202611'
  AND b.status = 'UNPAID'
  AND b.category = 'KOREKTIF'
  AND b.irisan_kind = 'NORMAL'
  AND (a.provider_amount IS NULL
       OR a.validation_status NOT IN ('VALID','PAID','PAID_NO_AMOUNT'));

SELECT count(*) AS target_rows FROM _requeue_target;

DROP TABLE IF EXISTS public.pitu_requeue_backup_20261121;
CREATE TABLE public.pitu_requeue_backup_20261121 AS
SELECT r.*
FROM public.pitu_sync_retry_queue r
JOIN _requeue_target t
  ON t.billing_id = r.billing_id AND t.period = r.period;

SELECT count(*) AS backup_rows FROM public.pitu_requeue_backup_20261121;

INSERT INTO public.pitu_sync_retry_queue (
  period, billing_id, customer_id, idpel, biller_id,
  status, attempt_count, next_retry_at, locked_at,
  last_error_type, last_error_message, source_job_id,
  created_at, updated_at
)
SELECT t.period, t.billing_id, t.customer_id, t.id_pelanggan, t.biller_id,
       'PENDING', 0, now(), NULL,
       'MANUAL_REQUEUE_20261121',
       'Manual requeue after KOREKTIF audit remediation',
       NULL, now(), now()
FROM _requeue_target t
ON CONFLICT (period, billing_id) DO UPDATE
SET status = 'PENDING',
    attempt_count = 0,
    next_retry_at = now(),
    locked_at = NULL,
    last_error_type = 'MANUAL_REQUEUE_20261121',
    last_error_message = 'Manual requeue after KOREKTIF audit remediation',
    updated_at = now();

-- Verifikasi: tidak boleh ada DEAD untuk populasi sasaran, dan semua baris
-- sasaran harus sudah PENDING/PROCESSING.
DO $verify$
DECLARE
  v_target bigint;
  v_dead bigint;
  v_live bigint;
BEGIN
  SELECT count(*) INTO v_target FROM _requeue_target;

  SELECT count(*) INTO v_dead
  FROM public.pitu_sync_retry_queue r
  JOIN _requeue_target t
    ON t.billing_id = r.billing_id AND t.period = r.period
  WHERE r.status = 'DEAD';

  SELECT count(*) INTO v_live
  FROM public.pitu_sync_retry_queue r
  JOIN _requeue_target t
    ON t.billing_id = r.billing_id AND t.period = r.period
  WHERE r.status IN ('PENDING','PROCESSING');

  IF v_dead <> 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL dead_remaining=%', v_dead;
  END IF;
  IF v_live < v_target THEN
    RAISE EXCEPTION 'VERIFY_FAIL live=% target=%', v_live, v_target;
  END IF;

  RAISE NOTICE 'VERIFY_OK requeue target=% live=%', v_target, v_live;
END
$verify$;

SELECT r.status, count(*) AS rows
FROM public.pitu_sync_retry_queue r
JOIN _requeue_target t
  ON t.billing_id = r.billing_id AND t.period = r.period
GROUP BY 1 ORDER BY 1;

COMMIT;
