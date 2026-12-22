-- Phase 105: tutup 43 IRISAN_CARRY 202611 yang sudah tercakup billing
-- IRISAN 202612 2 bulan. Trigger mengizinkan closure lewat jalur
-- provider-paid-close (amount & penalty tetap, status PAID, kind NORMAL).
BEGIN;

CREATE TABLE IF NOT EXISTS private.irisan_carry_close_202612 (
  billing_id uuid PRIMARY KEY,
  customer_id uuid NOT NULL,
  idpel text,
  period text NOT NULL,
  status text,
  amount numeric,
  penalty numeric,
  category text,
  irisan_kind text,
  version bigint,
  reason text,
  captured_at timestamptz NOT NULL DEFAULT now()
);

WITH targets AS (
  SELECT p.*, c.id_pelanggan,
         b.amount AS current_amount, b.period_months
  FROM public.billings b
  JOIN public.customers c ON c.id=b.customer_id
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN' AND b.period_months=2
    AND p.status='UNPAID' AND p.amount>0 AND p.irisan_kind='IRISAN_CARRY'
    AND p.amount BETWEEN b.amount*0.42 AND b.amount*0.58
    AND NOT EXISTS (
      SELECT 1 FROM public.payments pay
      WHERE pay.billing_id=p.id AND pay.status='PAID'
    )
)
INSERT INTO private.irisan_carry_close_202612 (
  billing_id, customer_id, idpel, period, status, amount, penalty,
  category, irisan_kind, version, reason
)
SELECT id, customer_id, id_pelanggan, period, status, amount, penalty,
       category, irisan_kind, version,
       'SUPERSEDED_BY_IRISAN_202612_2_MONTHS'
FROM targets
ON CONFLICT (billing_id) DO NOTHING;

SET bmax.allow_carry_provider_paid_close = 'on';

WITH targets AS (
  SELECT p.id
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN' AND b.period_months=2
    AND p.status='UNPAID' AND p.amount>0 AND p.irisan_kind='IRISAN_CARRY'
    AND p.amount BETWEEN b.amount*0.42 AND b.amount*0.58
    AND NOT EXISTS (
      SELECT 1 FROM public.payments pay
      WHERE pay.billing_id=p.id AND pay.status='PAID'
    )
)
UPDATE public.billings p
SET status='PAID',
    irisan_kind='NORMAL',
    category='KOREKTIF',
    updated_at=now(),
    version=coalesce(p.version,1)+1
FROM targets t
WHERE p.id=t.id
  AND p.status='UNPAID'
  AND p.irisan_kind='IRISAN_CARRY';

RESET bmax.allow_carry_provider_paid_close;

DO $$
DECLARE
  v_left bigint;
  v_backup bigint;
BEGIN
  SELECT count(*) INTO v_left
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN' AND b.period_months=2
    AND p.status='UNPAID' AND p.amount>0 AND p.irisan_kind='IRISAN_CARRY'
    AND p.amount BETWEEN b.amount*0.42 AND b.amount*0.58;

  SELECT count(*) INTO v_backup FROM private.irisan_carry_close_202612;

  RAISE NOTICE 'phase105: carry_left=%, backup=%', v_left, v_backup;
  IF v_left > 0 THEN
    RAISE EXCEPTION 'phase105 gagal: % carry tersisa', v_left;
  END IF;
END $$;

COMMIT;
