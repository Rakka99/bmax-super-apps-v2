-- ============================================================================
-- fix_provider_paid_reconciliation_20261121.sql
--
-- Tujuan:
--   Menutup billing lokal yang masih UNPAID padahal audit provider terbaru
--   menyatakan PAID / PAID_NO_AMOUNT (DETAIL_CODE_50 atau PAID_MESSAGE).
--
-- Tindakan:
--   - Non-carry: status PAID. Amount/penalty/admin dipertahankan sebagai nilai
--     historis, kecuali baris zero-amount yang penalty-nya dihapus.
--   - IRISAN_CARRY: status PAID + irisan_kind NORMAL. Amount/penalty tetap.
--     Trigger carry diizinkan close tanpa payment lokal hanya lewat session
--     flag bmax.allow_carry_provider_paid_close='on' dari session superuser,
--     karena provider sudah menyatakan lunas.
--
-- Backup: public.billing_provider_paid_reconciliation_20261121
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_provider_paid_reconciliation_20261121 (
  billing_id uuid PRIMARY KEY,
  customer_id uuid,
  id_pelanggan text,
  period text,
  old_status text,
  old_category text,
  old_irisan_kind text,
  old_amount numeric,
  old_penalty numeric,
  old_admin_bank numeric,
  provider_validation_status text,
  provider_reason text,
  provider_amount numeric,
  provider_period_raw text,
  action text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
INSERT INTO public.billing_provider_paid_reconciliation_20261121 (
  billing_id, customer_id, id_pelanggan, period,
  old_status, old_category, old_irisan_kind, old_amount, old_penalty, old_admin_bank,
  provider_validation_status, provider_reason, provider_amount, provider_period_raw, action
)
SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
       b.status, b.category, b.irisan_kind, b.amount, b.penalty, b.admin_bank,
       a.validation_status, a.provider_reason, a.provider_amount, a.provider_period_raw,
       CASE
         WHEN b.irisan_kind = 'IRISAN_CARRY' THEN 'CLOSE_CARRY_PROVIDER_PAID'
         WHEN coalesce(b.amount, 0) = 0 THEN 'CLOSE_ZERO_AMOUNT_PAID'
         ELSE 'CLOSE_PROVIDER_PAID_KEEP_AMOUNT'
       END
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND a.validation_status IN ('PAID','PAID_NO_AMOUNT')
ON CONFLICT (billing_id) DO NOTHING;

DO $$
DECLARE
  v_count bigint;
BEGIN
  SELECT count(*) INTO v_count
  FROM public.billing_provider_paid_reconciliation_20261121;
  IF v_count = 0 THEN
    RAISE EXCEPTION 'Tidak ada billing provider-PAID yang perlu direkonsiliasi';
  END IF;
  RAISE NOTICE 'Provider-PAID rows to reconcile: %', v_count;
END $$;

-- Non-carry: close and keep historical amount, except zero-amount anomalies.
UPDATE public.billings b
SET status = 'PAID',
    amount = CASE WHEN coalesce(x.old_amount, 0) = 0 THEN 0 ELSE b.amount END,
    penalty = CASE WHEN coalesce(x.old_amount, 0) = 0 THEN 0 ELSE b.penalty END,
    admin_bank = CASE WHEN coalesce(x.old_amount, 0) = 0 THEN 0 ELSE b.admin_bank END
FROM public.billing_provider_paid_reconciliation_20261121 x
WHERE b.id = x.billing_id
  AND b.status = 'UNPAID'
  AND b.irisan_kind <> 'IRISAN_CARRY';

-- Carry: close with the controlled provider-paid flag.
SET LOCAL bmax.allow_carry_provider_paid_close = 'on';

UPDATE public.billings b
SET status = 'PAID',
    irisan_kind = 'NORMAL'
FROM public.billing_provider_paid_reconciliation_20261121 x
WHERE b.id = x.billing_id
  AND b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_CARRY';

-- Remove auto-generated "Tagihan Lunas" notifications for these closures.
DELETE FROM public.user_notifications un
WHERE un.type = 'BILLING_PAID'
  AND un.entity_type = 'BILLING'
  AND un.entity_id IN (
    SELECT billing_id FROM public.billing_provider_paid_reconciliation_20261121
  );

-- Stop retry queue entries for closed rows.
UPDATE public.pitu_sync_retry_queue q
SET status = 'DONE',
    last_error_message = 'Provider-confirmed PAID reconciliation (2026-11-21)',
    updated_at = now()
WHERE q.billing_id IN (
  SELECT billing_id FROM public.billing_provider_paid_reconciliation_20261121
)
AND q.status IN ('PENDING','DEAD');

DO $$
DECLARE
  v_remaining bigint;
  v_carry_bad bigint;
BEGIN
  WITH latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  )
  SELECT count(*)
    INTO v_remaining
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND a.validation_status IN ('PAID','PAID_NO_AMOUNT');

  SELECT count(*)
    INTO v_carry_bad
  FROM public.billing_provider_paid_reconciliation_20261121 x
  JOIN public.billings b ON b.id = x.billing_id
  WHERE x.action = 'CLOSE_CARRY_PROVIDER_PAID'
    AND (b.status <> 'PAID' OR b.irisan_kind <> 'NORMAL' OR b.amount <> x.old_amount OR b.penalty <> x.old_penalty);

  IF v_remaining <> 0 THEN
    RAISE EXCEPTION 'Masih ada % billing UNPAID dengan provider PAID', v_remaining;
  END IF;
  IF v_carry_bad <> 0 THEN
    RAISE EXCEPTION 'Ada % carry yang tidak tertutup sesuai aturan', v_carry_bad;
  END IF;

  RAISE NOTICE 'OK: semua provider-PAID sudah PAID; carry tertutup dengan amount/penalty tetap';
END $$;

SELECT action, count(*) rows,
       sum(old_amount)::bigint old_amount_sum,
       sum(old_penalty)::bigint old_penalty_sum,
       sum(old_admin_bank)::bigint old_admin_sum
FROM public.billing_provider_paid_reconciliation_20261121
GROUP BY action ORDER BY action;

COMMIT;
