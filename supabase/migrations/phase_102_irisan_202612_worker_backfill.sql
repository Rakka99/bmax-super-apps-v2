-- Backfill 202 audit consolidated worker yang belum punya billing 202612.
-- Aman: insert IRISAN_MURNI dari audit, tutup baris NORMAL/IRISAN_MURNI
-- sebelumnya yang UNPAID tanpa payment, sisakan IRISAN_CARRY untuk review.
BEGIN;

CREATE TEMP TABLE tmp_irisan_202612_worker_targets ON COMMIT DROP AS
WITH latest AS (
  SELECT DISTINCT ON (a.idpel)
         a.idpel,
         a.provider_amount,
         a.provider_period_raw,
         CASE
           WHEN a.provider_period_raw ~* '3[[:space:]]*bulan'
             OR a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$'
           THEN 3 ELSE 2
         END AS months
  FROM public.pitu_inquiry_audit a
  WHERE a.period = '202612'
    AND a.provider_status = 'SUCCESS'
    AND a.provider_amount IS NOT NULL
    AND a.provider_amount > 0
    AND a.metadata->>'normalized_provider_period' = '202612'
    AND (
      a.provider_period_raw ~* '(2|3)[[:space:]]*bulan'
      OR a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}(,[A-Z]{3}[0-9]{2})?$'
    )
  ORDER BY a.idpel, a.last_queried_at DESC NULLS LAST
)
SELECT l.idpel,
       l.provider_amount,
       l.provider_period_raw,
       l.months,
       c.id AS customer_id,
       c.biller_id,
       c.ulp_id,
       c.rbm_code
FROM latest l
JOIN public.customers c ON c.id_pelanggan = l.idpel
LEFT JOIN public.billings b ON b.customer_id = c.id AND b.period = '202612'
WHERE b.id IS NULL;

DROP TABLE IF EXISTS private.irisan_202612_worker_targets;
CREATE TABLE private.irisan_202612_worker_targets AS
SELECT * FROM tmp_irisan_202612_worker_targets;

INSERT INTO public.billings (
  customer_id, period, amount, admin_bank, status, category, due_date,
  biller_id, ulp_id, created_at, updated_at, source, external_reference,
  synced_at, penalty, rbm_code,
  nominal_status, nominal_source, nominal_checked_at, irisan_kind, version
)
SELECT t.customer_id, '202612', t.provider_amount, 0, 'UNPAID', 'IRISAN', NULL,
       t.biller_id, t.ulp_id, now(), now(), 'API', 'PITU-202612-' || t.idpel,
       now(), 0, t.rbm_code,
       'AVAILABLE', 'PITU_PROVIDER', now(), 'IRISAN_MURNI', 1
FROM tmp_irisan_202612_worker_targets t
WHERE NOT EXISTS (
  SELECT 1 FROM public.billings b
  WHERE b.customer_id = t.customer_id AND b.period = '202612'
)
ON CONFLICT (customer_id, period) DO NOTHING;

CREATE TABLE IF NOT EXISTS private.irisan_202612_worker_prev (
  billing_id uuid PRIMARY KEY,
  customer_id uuid NOT NULL,
  idpel text,
  period text NOT NULL,
  status text,
  amount numeric,
  admin_bank numeric,
  penalty numeric,
  category text,
  irisan_kind text,
  version bigint,
  captured_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO private.irisan_202612_worker_prev (
  billing_id, customer_id, idpel, period, status, amount, admin_bank,
  penalty, category, irisan_kind, version
)
SELECT b.id, b.customer_id, t.idpel, b.period, b.status, b.amount,
       b.admin_bank, b.penalty, b.category, b.irisan_kind, b.version
FROM tmp_irisan_202612_worker_targets t
JOIN public.billings b ON b.customer_id = t.customer_id
WHERE b.period IN ('202610', '202611')
  AND b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind IN ('NORMAL', 'IRISAN_MURNI')
  AND NOT EXISTS (
    SELECT 1 FROM public.payments p
    WHERE p.billing_id = b.id AND p.status = 'PAID'
  )
ON CONFLICT (billing_id) DO NOTHING;

DROP TABLE IF EXISTS private.irisan_202612_worker_review;
CREATE TABLE private.irisan_202612_worker_review AS
SELECT t.idpel, t.customer_id, t.provider_amount, t.provider_period_raw,
       b.id AS billing_id, b.period, b.status, b.amount, b.penalty,
       b.category, b.irisan_kind, now() AS captured_at
FROM tmp_irisan_202612_worker_targets t
JOIN public.billings b ON b.customer_id = t.customer_id
WHERE b.period IN ('202610', '202611')
  AND b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind = 'IRISAN_CARRY';

UPDATE public.billings b
SET status = 'PAID',
    amount = 0,
    admin_bank = 0,
    penalty = 0,
    category = 'KOREKTIF',
    irisan_kind = 'NORMAL',
    nominal_status = 'AVAILABLE',
    nominal_source = 'IRISAN_CONSOLIDATED_202612',
    nominal_checked_at = now(),
    synced_at = now(),
    updated_at = now(),
    version = coalesce(b.version, 1) + 1
FROM private.irisan_202612_worker_prev p
WHERE b.id = p.billing_id
  AND b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind = 'NORMAL';

UPDATE public.billings b
SET status = 'PAID',
    amount = 0,
    admin_bank = 0,
    penalty = 0,
    category = 'IRISAN',
    irisan_kind = 'IRISAN_MURNI',
    nominal_status = 'AVAILABLE',
    nominal_source = 'IRISAN_CONSOLIDATED_202612',
    nominal_checked_at = now(),
    synced_at = now(),
    updated_at = now(),
    version = coalesce(b.version, 1) + 1
FROM private.irisan_202612_worker_prev p
WHERE b.id = p.billing_id
  AND b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind = 'IRISAN_MURNI';

UPDATE public.pitu_inquiry_audit a
SET validation_status = 'VALID',
    provider_reason = 'SUCCESS_WITH_BILL',
    metadata = coalesce(a.metadata, '{}'::jsonb) || jsonb_build_object(
      'previous_validation_status', a.validation_status,
      'previous_provider_reason', a.provider_reason,
      'classification', 'IRISAN_MURNI',
      'backfill', 'IRISAN_202612_WORKER'
    )
FROM tmp_irisan_202612_worker_targets t
WHERE a.idpel = t.idpel
  AND a.period = '202612'
  AND a.provider_reason = 'PROVIDER_CONSOLIDATED_PERIOD'
  AND a.validation_status = 'REJECTED';

DO $$
DECLARE
  v_targets bigint;
  v_inserted bigint;
  v_missing bigint;
  v_amount_mismatch bigint;
  v_prev_left bigint;
  v_carry_review bigint;
BEGIN
  SELECT count(*) INTO v_targets FROM tmp_irisan_202612_worker_targets;

  SELECT count(*) INTO v_inserted
  FROM tmp_irisan_202612_worker_targets t
  JOIN public.billings b
    ON b.customer_id = t.customer_id AND b.period = '202612'
  WHERE b.irisan_kind = 'IRISAN_MURNI' AND b.category = 'IRISAN';

  SELECT count(*) INTO v_missing
  FROM tmp_irisan_202612_worker_targets t
  WHERE NOT EXISTS (
    SELECT 1 FROM public.billings b
    WHERE b.customer_id = t.customer_id
      AND b.period = '202612'
      AND b.irisan_kind = 'IRISAN_MURNI'
      AND b.category = 'IRISAN'
  );

  SELECT count(*) INTO v_amount_mismatch
  FROM tmp_irisan_202612_worker_targets t
  JOIN public.billings b
    ON b.customer_id = t.customer_id AND b.period = '202612'
  WHERE b.irisan_kind = 'IRISAN_MURNI'
    AND abs(b.amount - t.provider_amount) > 0.01;

  SELECT count(*) INTO v_prev_left
  FROM tmp_irisan_202612_worker_targets t
  JOIN public.billings b ON b.customer_id = t.customer_id
  WHERE b.status = 'UNPAID'
    AND b.amount > 0
    AND b.irisan_kind IN ('NORMAL', 'IRISAN_MURNI')
    AND b.period IN ('202610', '202611');

  SELECT count(*) INTO v_carry_review FROM private.irisan_202612_worker_review;

  RAISE NOTICE 'worker IRISAN backfill: targets=%, inserted=%, missing=%, amount_mismatch=%, prev_left=%, carry_review=%',
    v_targets, v_inserted, v_missing, v_amount_mismatch, v_prev_left, v_carry_review;

  IF v_missing > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % target belum IRISAN_MURNI', v_missing;
  END IF;
  IF v_amount_mismatch > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % amount mismatch', v_amount_mismatch;
  END IF;
  IF v_prev_left > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % baris NORMAL/MURNI UNPAID tersisa', v_prev_left;
  END IF;
END $$;

COMMIT;
