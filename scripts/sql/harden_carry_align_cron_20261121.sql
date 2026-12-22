-- ============================================================================
-- harden_carry_align_cron_20261121.sql
--
-- 1) Membuat log perubahan amount IRISAN_CARRY agar setiap koreksi otomatis
--    memiliki jejak audit (old_amount, new_amount, provider_amount).
-- 2) Mengubah command cron job 24 agar MENULIS LOG lebih dulu, baru UPDATE.
-- 3) Melengkapi backup 4 baris yang ter-update saat uji manual 12:36:41 UTC.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_carry_amount_align_log (
  id bigserial PRIMARY KEY,
  billing_id uuid NOT NULL,
  customer_id uuid,
  id_pelanggan text,
  period text,
  old_amount numeric,
  new_amount numeric,
  provider_amount numeric,
  old_penalty numeric,
  reason text NOT NULL DEFAULT 'CRON_PROVIDER_ALIGN',
  captured_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_carry_align_log_billing
  ON public.billing_carry_amount_align_log (billing_id, captured_at DESC);

-- Lengkapi backup 4 baris hasil uji manual (amount lama = provider - denda daya).
WITH manual AS (
  SELECT b.id, b.customer_id, c.id_pelanggan, c.daya, b.period,
         b.amount AS new_amount, b.penalty,
         CASE
           WHEN c.daya IN (450,900) THEN 3000
           WHEN c.daya = 1300 THEN 5000
           WHEN c.daya = 2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount * 0.03, 0), 75000)
           WHEN c.daya > 14000 THEN GREATEST(round(b.amount * 0.03, 0), 100000)
           ELSE NULL
         END AS expected_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN public.billing_carry_amount_backup_20261121 x ON x.billing_id = b.id
  WHERE b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY'
    AND b.status = 'UNPAID'
    AND b.penalty = 0
    AND b.updated_at >= '2026-11-21 12:36:30+00'
    AND b.updated_at < '2026-11-21 12:37:00+00'
    AND x.billing_id IS NULL
)
INSERT INTO public.billing_carry_amount_backup_20261121 (
  billing_id, customer_id, id_pelanggan, daya, period,
  old_amount, old_penalty, provider_amount, diff, expected_penalty, reason
)
SELECT id, customer_id, id_pelanggan, daya, period,
       new_amount - expected_penalty, penalty, new_amount,
       expected_penalty, expected_penalty, 'CARRY_PROVIDER_PENALTY_EMBEDDED_MANUAL_TEST'
FROM manual
WHERE expected_penalty IS NOT NULL
ON CONFLICT (billing_id) DO NOTHING;

WITH manual AS (
  SELECT b.id, b.customer_id, c.id_pelanggan, c.daya, b.period,
         b.amount AS new_amount, b.penalty,
         CASE
           WHEN c.daya IN (450,900) THEN 3000
           WHEN c.daya = 1300 THEN 5000
           WHEN c.daya = 2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount * 0.03, 0), 75000)
           WHEN c.daya > 14000 THEN GREATEST(round(b.amount * 0.03, 0), 100000)
           ELSE NULL
         END AS expected_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN public.billing_carry_amount_align_log l ON l.billing_id = b.id
  WHERE b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY'
    AND b.status = 'UNPAID'
    AND b.penalty = 0
    AND b.updated_at >= '2026-11-21 12:36:30+00'
    AND b.updated_at < '2026-11-21 12:37:00+00'
    AND l.billing_id IS NULL
)
INSERT INTO public.billing_carry_amount_align_log (
  billing_id, customer_id, id_pelanggan, period,
  old_amount, new_amount, provider_amount, old_penalty, reason
)
SELECT id, customer_id, id_pelanggan, period,
       new_amount - expected_penalty, new_amount, new_amount, penalty,
       'RECONSTRUCTED_MANUAL_TEST'
FROM manual
WHERE expected_penalty IS NOT NULL;

SELECT cron.alter_job(
  24,
  command => $cmd$
    SET bmax.allow_carry_amount_correction = 'on';

    WITH latest AS (
      SELECT DISTINCT ON (idpel, period)
             idpel, period, provider_amount
      FROM public.pitu_inquiry_audit
      WHERE period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND provider_amount IS NOT NULL
      ORDER BY idpel, period, last_queried_at DESC NULLS LAST
    ),
    target AS (
      SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
             b.amount AS old_amount, l.provider_amount AS new_amount,
             b.penalty AS old_penalty
      FROM public.billings b
      JOIN public.customers c ON c.id = b.customer_id
      JOIN latest l ON l.idpel = c.id_pelanggan AND l.period = b.period
      WHERE b.status = 'UNPAID'
        AND b.period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND b.irisan_kind = 'IRISAN_CARRY'
        AND b.penalty = 0
        AND l.provider_amount > b.amount
    ),
    logged AS (
      INSERT INTO public.billing_carry_amount_align_log (
        billing_id, customer_id, id_pelanggan, period,
        old_amount, new_amount, provider_amount, old_penalty, reason
      )
      SELECT id, customer_id, id_pelanggan, period,
             old_amount, new_amount, new_amount, old_penalty,
             'CRON_PROVIDER_ALIGN'
      FROM target
      RETURNING billing_id, new_amount
    )
    UPDATE public.billings b
    SET amount = l.new_amount,
        updated_at = now()
    FROM logged l
    WHERE b.id = l.billing_id;

    RESET bmax.allow_carry_amount_correction;
  $cmd$
);

COMMIT;

SELECT count(*) AS backup_rows FROM public.billing_carry_amount_backup_20261121;
SELECT reason, count(*) AS rows, sum(new_amount - old_amount)::bigint AS added
FROM public.billing_carry_amount_align_log
GROUP BY reason ORDER BY reason;
SELECT jobid, jobname, schedule, active FROM cron.job WHERE jobid = 24;
