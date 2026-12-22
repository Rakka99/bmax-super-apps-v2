-- ============================================================================
-- create_provider_paid_carry_close_cron_20261121.sql
--
-- Worker 53511/53517 sengaja tidak menutup IRISAN_CARRY; ia hanya menulis
-- audit. Ketika provider menyatakan PAID / PAID_NO_AMOUNT, baris carry harus
-- ditutup ke NORMAL/PAID dengan amount/penalty tetap.
--
-- Job ini:
--   - hanya menyentuh IRISAN_CARRY UNPAID periode berjalan,
--   - hanya bila audit terbaru validation_status PAID / PAID_NO_AMOUNT, atau
--     REJECTED / IRISAN_CARRY_IMMUTABLE_BY_WORKER dengan provider_amount
--     NULL/0, provider_period_raw NULL, dan stand_meter NULL (provider PAID
--     lewat jalur guard worker),
--   - memakai flag superuser bmax.allow_carry_provider_paid_close='on',
--   - mencatat setiap penutupan ke billing_provider_paid_carry_close_log,
--   - menghapus notifikasi BILLING_PAID otomatis untuk baris tersebut.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS public.billing_provider_paid_carry_close_log (
  id bigserial PRIMARY KEY,
  billing_id uuid NOT NULL,
  customer_id uuid,
  id_pelanggan text,
  period text,
  amount numeric,
  penalty numeric,
  validation_status text,
  provider_reason text,
  captured_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_provider_paid_carry_close_log_billing
  ON public.billing_provider_paid_carry_close_log (billing_id, captured_at DESC);

SELECT cron.unschedule('pln-provider-paid-carry-close-1m')
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-provider-paid-carry-close-1m');

SELECT cron.schedule(
  'pln-provider-paid-carry-close-1m',
  '* * * * *',
  $cmd$
    SET bmax.allow_carry_provider_paid_close = 'on';

    WITH latest AS (
      SELECT DISTINCT ON (idpel, period)
             idpel, period, validation_status, provider_reason
      FROM public.pitu_inquiry_audit
      WHERE period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND (
          validation_status IN ('PAID','PAID_NO_AMOUNT')
          OR (
            validation_status = 'REJECTED'
            AND provider_reason = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER'
            AND provider_status = 'SUCCESS'
            AND coalesce(provider_amount, 0) <= 0
            AND provider_period_raw IS NULL
            AND metadata->>'stand_meter' IS NULL
          )
        )
      ORDER BY idpel, period, last_queried_at DESC NULLS LAST
    ),
    target AS (
      SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
             b.amount, b.penalty, a.validation_status, a.provider_reason
      FROM public.billings b
      JOIN public.customers c ON c.id = b.customer_id
      JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
      WHERE b.status = 'UNPAID'
        AND b.period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND b.irisan_kind = 'IRISAN_CARRY'
    ),
    logged AS (
      INSERT INTO public.billing_provider_paid_carry_close_log (
        billing_id, customer_id, id_pelanggan, period,
        amount, penalty, validation_status, provider_reason
      )
      SELECT id, customer_id, id_pelanggan, period,
             amount, penalty, validation_status, provider_reason
      FROM target
      RETURNING billing_id
    )
    UPDATE public.billings b
    SET status = 'PAID',
        irisan_kind = 'NORMAL',
        updated_at = now()
    FROM logged l
    WHERE b.id = l.billing_id;

    DELETE FROM public.user_notifications un
    WHERE un.type = 'BILLING_PAID'
      AND un.entity_type = 'BILLING'
      AND un.entity_id IN (
        SELECT billing_id FROM public.billing_provider_paid_carry_close_log
      );

    RESET bmax.allow_carry_provider_paid_close;
  $cmd$
);

SELECT jobid, jobname, schedule, username, active
FROM cron.job
WHERE jobname = 'pln-provider-paid-carry-close-1m';
