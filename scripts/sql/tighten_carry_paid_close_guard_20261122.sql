-- ============================================================================
-- tighten_carry_paid_close_guard_20261122.sql
--
-- Memperketat job 30 `pln-provider-paid-carry-close-1m` tanpa mengubah jobid.
-- Guard-PAID hanya dikenali bila provider tidak mengirim nominal, period,
-- maupun stand meter:
--   provider_amount <= 0
--   provider_period_raw IS NULL
--   metadata->>'stand_meter' IS NULL
--
-- Bukti:
--   - 283/283 carry yang ditutup 2026-11-22 memiliki ketiga tanda kosong.
--   - 587/587 carry BILLING_AVAILABLE yang masih UNPAID memiliki period dan
--     stand meter terisi.
--
-- Memakai cron.alter_job agar jobid 30 tetap.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

INSERT INTO public.cron_job_backup_20261122 (
  jobid, jobname, schedule, command, nodename, nodeport, database, username, active
)
SELECT j.jobid, j.jobname, j.schedule, j.command, j.nodename, j.nodeport,
       j.database, j.username, j.active
FROM cron.job j
WHERE j.jobid = 30
  AND NOT EXISTS (
    SELECT 1 FROM public.cron_job_backup_20261122 b WHERE b.jobid = 30
  );

SELECT cron.alter_job(
  30,
  NULL,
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

SELECT jobid, jobname, schedule, username, active,
       (command LIKE '%provider_period_raw IS NULL%') has_period_guard,
       (command LIKE '%stand_meter%') has_stand_guard
FROM cron.job
WHERE jobid = 30;

SELECT count(*) AS backup_rows
FROM public.cron_job_backup_20261122
WHERE jobid = 30;
