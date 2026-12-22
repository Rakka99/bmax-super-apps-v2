-- ============================================================================
-- fix_irisan_murni_late_20261121.sql
--
-- 535110427921 (1300 VA, 202611, IRISAN_MURNI): audit baru 12:42:16 UTC
-- menemukan provider_amount 177.268, sedangkan lokal 172.268 (selisih 5.000 =
-- denda daya 1300). Worker 53511 menolak refresh periode konsolidasi
-- (PROVIDER_CONSOLIDATED_PERIOD), sehingga baris tertinggal.
--
-- Bentuk kanonik IRISAN_MURNI: amount = provider_amount, penalty = 0.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_irisan_murni_align_backup_20261121 (
  billing_id uuid PRIMARY KEY,
  customer_id uuid,
  id_pelanggan text,
  period text,
  old_amount numeric,
  old_penalty numeric,
  provider_amount numeric,
  provider_period_raw text,
  reason text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
INSERT INTO public.billing_irisan_murni_align_backup_20261121 (
  billing_id, customer_id, id_pelanggan, period,
  old_amount, old_penalty, provider_amount, provider_period_raw, reason
)
SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
       b.amount, b.penalty, a.provider_amount, a.provider_period_raw,
       'IRISAN_MURNI_PROVIDER_AMOUNT_LATE'
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND b.period = '202611'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND a.provider_amount IS NOT NULL
  AND a.provider_amount > b.amount + b.penalty
ON CONFLICT (billing_id) DO NOTHING;

UPDATE public.billings b
SET amount = x.provider_amount,
    penalty = 0,
    updated_at = now()
FROM public.billing_irisan_murni_align_backup_20261121 x
WHERE b.id = x.billing_id
  AND b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_MURNI';

DO $$
DECLARE
  v_diff bigint;
  v_penalty bigint;
BEGIN
  WITH latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  )
  SELECT count(*) FILTER (WHERE a.provider_amount IS NOT NULL AND a.provider_amount <> b.amount + b.penalty),
         count(*) FILTER (WHERE b.penalty <> 0)
    INTO v_diff, v_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.period = '202611'
    AND b.irisan_kind = 'IRISAN_MURNI';

  IF v_diff <> 0 THEN
    RAISE EXCEPTION 'Masih ada % IRISAN_MURNI dengan selisih provider', v_diff;
  END IF;
  IF v_penalty <> 0 THEN
    RAISE EXCEPTION 'Masih ada % IRISAN_MURNI dengan penalty bukan 0', v_penalty;
  END IF;

  RAISE NOTICE 'OK: IRISAN_MURNI 202611 kanonik amount = provider_amount, penalty 0';
END $$;

SELECT count(*) AS corrected_rows,
       sum(old_amount)::bigint AS old_amount_sum,
       sum(provider_amount)::bigint AS new_amount_sum,
       sum(provider_amount - old_amount)::bigint AS added
FROM public.billing_irisan_murni_align_backup_20261121;

COMMIT;
