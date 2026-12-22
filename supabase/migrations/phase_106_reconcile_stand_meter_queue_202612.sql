-- Phase 106: rekonsiliasi queue stand meter 202612.
-- Banyak baris PENDING sudah punya stand_meter di billings (worker menulis
-- langsung ke billings) atau sudah PAID. Tandai DONE agar backlog akurat.
BEGIN;

CREATE TABLE IF NOT EXISTS private.stand_meter_queue_reconcile_20261202 (
  queue_id uuid PRIMARY KEY,
  idpel text,
  period text,
  status_before text,
  reason text,
  captured_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO private.stand_meter_queue_reconcile_20261202
  (queue_id, idpel, period, status_before, reason)
SELECT q.id, q.idpel, q.period, q.status,
       CASE WHEN b.status='PAID' THEN 'PAID_SKIPPED' ELSE 'METER_PRESENT' END
FROM public.pitu_stand_meter_queue q
JOIN public.customers c ON c.id_pelanggan=q.idpel
JOIN public.billings b ON b.customer_id=c.id AND b.period=q.period
WHERE q.period='202612' AND q.status='PENDING'
  AND (
    (b.stand_meter IS NOT NULL AND btrim(b.stand_meter)<>'')
    OR b.status='PAID'
  )
ON CONFLICT (queue_id) DO NOTHING;

-- Sudah ada meter: selesai.
UPDATE public.pitu_stand_meter_queue q
SET status='DONE', updated_at=now(),
    last_error='RECONCILED_METER_PRESENT'
WHERE q.period='202612' AND q.status='PENDING'
  AND EXISTS (
    SELECT 1
    FROM public.customers c
    JOIN public.billings b ON b.customer_id=c.id
    WHERE c.id_pelanggan=q.idpel AND b.period=q.period
      AND b.stand_meter IS NOT NULL AND btrim(b.stand_meter)<>''
  );

-- PAID tidak diproses lane stand meter.
UPDATE public.pitu_stand_meter_queue q
SET status='DONE', updated_at=now(),
    last_error='SKIPPED_PAID'
WHERE q.period='202612' AND q.status='PENDING'
  AND EXISTS (
    SELECT 1
    FROM public.customers c
    JOIN public.billings b ON b.customer_id=c.id
    WHERE c.id_pelanggan=q.idpel AND b.period=q.period
      AND b.status='PAID'
  );

DO $$
DECLARE
  v_pending bigint;
  v_stale bigint;
BEGIN
  SELECT count(*) INTO v_pending
  FROM public.pitu_stand_meter_queue
  WHERE period='202612' AND status='PENDING';

  SELECT count(*) INTO v_stale
  FROM public.pitu_stand_meter_queue q
  JOIN public.customers c ON c.id_pelanggan=q.idpel
  JOIN public.billings b ON b.customer_id=c.id AND b.period=q.period
  WHERE q.period='202612' AND q.status='PENDING'
    AND ((b.stand_meter IS NOT NULL AND btrim(b.stand_meter)<>'') OR b.status='PAID');

  RAISE NOTICE 'phase106: pending=%, stale_left=%', v_pending, v_stale;
  IF v_stale > 0 THEN
    RAISE EXCEPTION 'phase106 gagal: % stale queue tersisa', v_stale;
  END IF;
END $$;

COMMIT;
