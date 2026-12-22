-- ============================================================================
-- requeue_no_provider_202611_20261121.sql
--
-- Requeue 3 baris KOREKTIF NORMAL 202611 yang belum punya provider_amount:
--   535110062603 (DEAD), 535110183619 (DEAD), 535111192686 (ERROR transien).
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

UPDATE public.pitu_sync_retry_queue q
SET status = 'PENDING',
    attempt_count = 0,
    next_retry_at = now(),
    locked_at = NULL,
    last_error_type = NULL,
    last_error_message = NULL,
    updated_at = now()
WHERE q.period = '202611'
  AND q.idpel IN ('535110062603','535110183619')
  AND q.status IN ('DEAD','DONE');

INSERT INTO public.pitu_sync_retry_queue (
  period, billing_id, customer_id, idpel, biller_id,
  status, attempt_count, next_retry_at, last_error_type, last_error_message
)
SELECT b.period, b.id, b.customer_id, c.id_pelanggan, b.biller_id,
       'PENDING', 0, now(), NULL, NULL
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
WHERE c.id_pelanggan = '535111192686'
  AND b.period = '202611'
ON CONFLICT (period, billing_id) DO UPDATE
SET status = 'PENDING',
    attempt_count = 0,
    next_retry_at = now(),
    locked_at = NULL,
    last_error_type = NULL,
    last_error_message = NULL,
    updated_at = now();

SELECT q.idpel, q.period, q.status, q.attempt_count, q.next_retry_at::timestamp(0)
FROM public.pitu_sync_retry_queue q
WHERE q.period = '202611'
  AND q.idpel IN ('535110062603','535110183619','535111192686')
ORDER BY q.idpel;

COMMIT;
