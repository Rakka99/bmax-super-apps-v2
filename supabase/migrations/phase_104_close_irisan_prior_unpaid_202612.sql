-- Phase 104: tutup tagihan lama yang sudah tercakup billing IRISAN 202612.
-- Aman: hanya 202611 NORMAL/IRISAN_MURNI UNPAID tanpa payment.
-- Tidak menyentuh IRISAN_CARRY (review) dan 202610 (di luar periode 2 bulan).
BEGIN;

CREATE TABLE IF NOT EXISTS private.irisan_202612_sweep_prev (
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

WITH candidates AS (
  SELECT p.*
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN'
    AND p.status='UNPAID' AND p.amount>0
    AND p.irisan_kind IN ('NORMAL','IRISAN_MURNI')
    AND NOT EXISTS (
      SELECT 1 FROM public.payments pay
      WHERE pay.billing_id=p.id AND pay.status='PAID'
    )
)
INSERT INTO private.irisan_202612_sweep_prev (
  billing_id, customer_id, idpel, period, status, amount, admin_bank,
  penalty, category, irisan_kind, version
)
SELECT c.id, c.customer_id, cu.id_pelanggan, c.period, c.status, c.amount,
       c.admin_bank, c.penalty, c.category, c.irisan_kind, c.version
FROM candidates c
LEFT JOIN public.customers cu ON cu.id=c.customer_id
ON CONFLICT (billing_id) DO NOTHING;

WITH candidates AS (
  SELECT p.id
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN'
    AND p.status='UNPAID' AND p.amount>0
    AND p.irisan_kind IN ('NORMAL','IRISAN_MURNI')
    AND NOT EXISTS (
      SELECT 1 FROM public.payments pay
      WHERE pay.billing_id=p.id AND pay.status='PAID'
    )
)
UPDATE public.billings b
SET status='PAID',
    amount=0,
    admin_bank=0,
    penalty=0,
    category='KOREKTIF',
    irisan_kind='NORMAL',
    nominal_status='AVAILABLE',
    nominal_source='IRISAN_CONSOLIDATED_202612',
    nominal_checked_at=now(),
    synced_at=now(),
    updated_at=now(),
    version=coalesce(b.version,1)+1
FROM candidates c
WHERE b.id=c.id
  AND b.status='UNPAID'
  AND b.amount>0
  AND b.irisan_kind IN ('NORMAL','IRISAN_MURNI');

DO $$
DECLARE
  v_safe_left bigint;
  v_carry bigint;
  v_old_202610 bigint;
BEGIN
  SELECT count(*) INTO v_safe_left
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202611'
  WHERE b.period='202612' AND b.category='IRISAN'
    AND p.status='UNPAID' AND p.amount>0
    AND p.irisan_kind IN ('NORMAL','IRISAN_MURNI');

  SELECT count(*) INTO v_carry
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period IN ('202610','202611')
  WHERE b.period='202612' AND b.category='IRISAN'
    AND p.status='UNPAID' AND p.amount>0
    AND p.irisan_kind='IRISAN_CARRY';

  SELECT count(*) INTO v_old_202610
  FROM public.billings b
  JOIN public.billings p ON p.customer_id=b.customer_id AND p.period='202610'
  WHERE b.period='202612' AND b.category='IRISAN' AND b.period_months=2
    AND p.status='UNPAID' AND p.amount>0
    AND p.irisan_kind IN ('NORMAL','IRISAN_MURNI');

  RAISE NOTICE 'phase104: safe_left=%, carry_review=%, old_202610_left=%',
    v_safe_left, v_carry, v_old_202610;

  IF v_safe_left > 0 THEN
    RAISE EXCEPTION 'phase104 gagal: % baris 202611 NORMAL/MURNI masih UNPAID', v_safe_left;
  END IF;
END $$;

COMMIT;
