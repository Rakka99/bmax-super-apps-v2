-- ============================================================================
-- create_irisan_murni_align_cron_20261121.sql
--
-- Pengawal IRISAN_MURNI: audit baru untuk periode konsolidasi di 53511 dapat
-- ditolak worker (PROVIDER_CONSOLIDATED_PERIOD), sehingga amount tertinggal.
-- Job ini menjaga bentuk kanonik amount = provider_amount, penalty = 0.
--
-- Hanya:
--   - menaikkan total bila provider_amount > amount + penalty, atau
--   - merapikan bentuk split (amount + penalty = provider_amount, penalty > 0)
--     tanpa mengubah total.
-- Tidak pernah menurunkan tagihan.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS public.billing_irisan_murni_align_log (
  id bigserial PRIMARY KEY,
  billing_id uuid NOT NULL,
  customer_id uuid,
  id_pelanggan text,
  period text,
  old_amount numeric,
  old_penalty numeric,
  new_amount numeric,
  provider_amount numeric,
  reason text NOT NULL DEFAULT 'CRON_IRISAN_MURNI_ALIGN',
  captured_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_irisan_murni_align_log_billing
  ON public.billing_irisan_murni_align_log (billing_id, captured_at DESC);

SELECT cron.unschedule('pln-irisan-murni-align-1m')
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-irisan-murni-align-1m');

SELECT cron.schedule(
  'pln-irisan-murni-align-1m',
  '* * * * *',
  $cmd$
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
             b.amount AS old_amount, b.penalty AS old_penalty,
             a.provider_amount AS new_amount
      FROM public.billings b
      JOIN public.customers c ON c.id = b.customer_id
      JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
      WHERE b.status = 'UNPAID'
        AND b.period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND b.irisan_kind = 'IRISAN_MURNI'
        AND a.provider_amount IS NOT NULL
        AND (
          a.provider_amount > b.amount + b.penalty
          OR (a.provider_amount = b.amount + b.penalty AND b.penalty > 0)
        )
    ),
    logged AS (
      INSERT INTO public.billing_irisan_murni_align_log (
        billing_id, customer_id, id_pelanggan, period,
        old_amount, old_penalty, new_amount, provider_amount, reason
      )
      SELECT id, customer_id, id_pelanggan, period,
             old_amount, old_penalty, new_amount, new_amount,
             'CRON_IRISAN_MURNI_ALIGN'
      FROM target
      RETURNING billing_id, new_amount
    )
    UPDATE public.billings b
    SET amount = l.new_amount,
        penalty = 0,
        updated_at = now()
    FROM logged l
    WHERE b.id = l.billing_id;
  $cmd$
);

SELECT jobid, jobname, schedule, username, active
FROM cron.job
WHERE jobname = 'pln-irisan-murni-align-1m';
