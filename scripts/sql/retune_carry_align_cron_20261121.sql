-- ============================================================================
-- retune_carry_align_cron_20261121.sql
--
-- Mengganti job 24 (setiap 5 menit) dengan job setiap menit agar selisih baru
-- dari audit worker cepat tertutup. Command tetap menulis log lebih dulu.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

SELECT cron.unschedule(24)
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobid = 24);

SELECT cron.unschedule('pln-carry-provider-align-1m')
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-carry-provider-align-1m');

SELECT cron.schedule(
  'pln-carry-provider-align-1m',
  '* * * * *',
  $cmd$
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

SELECT jobid, jobname, schedule, username, active
FROM cron.job
WHERE jobname = 'pln-carry-provider-align-1m';
