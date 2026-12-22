-- ============================================================================
-- extend_carry_paid_close_guard_20261122.sql
--
-- Tujuan:
--   Job 27 `pln-provider-paid-carry-close-1m` semula hanya menutup carry bila
--   audit berstatus PAID / PAID_NO_AMOUNT. Worker carry guard menulis audit
--   REJECTED / IRISAN_CARRY_IMMUTABLE_BY_WORKER ketika provider menyatakan
--   PAID, sehingga baris tersebut tidak pernah ditutup dan terus di-inquiry.
--
-- Perluasan:
--   Carry UNPAID periode berjalan juga ditutup bila audit terakhir:
--     - validation_status = 'REJECTED'
--     - provider_reason   = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER'
--     - provider_status   = 'SUCCESS'
--     - provider_amount IS NULL atau <= 0
--     - provider_period_raw IS NULL
--     - metadata->>'stand_meter' IS NULL
--   Nominal/period/stand meter provider yang terisi berarti BILLING_AVAILABLE
--   dan tidak boleh ditutup.
--
-- Bukti:
--   - 283 carry yang ditutup 2026-11-22 semuanya berasal dari jalur ini
--     (provider_amount NULL, HTTP 200 SUCCESS, BILL_ALREADY_PAID).
--   - 587 carry yang masih UNPAID semuanya provider_amount > 0.
--   - Uji rollback: 1 baris sintetis PAID masuk target, kontrol > 0 tidak.
--
-- Backup definisi job: cron_job_backup_20261122.
--
-- CATATAN: script ini adalah migrasi satu kali dan sudah dijalankan
-- 2026-11-22. Jangan dijalankan ulang karena akan membuat jobid baru. Untuk
-- memperbarui definisi job yang sedang aktif gunakan
-- `tighten_carry_paid_close_guard_20261122.sql` (cron.alter_job).
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS public.cron_job_backup_20261122 (
  jobid bigint,
  jobname text,
  schedule text,
  command text,
  nodename text,
  nodeport integer,
  database text,
  username text,
  active boolean,
  backed_up_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO public.cron_job_backup_20261122 (
  jobid, jobname, schedule, command, nodename, nodeport, database, username, active
)
SELECT j.jobid, j.jobname, j.schedule, j.command, j.nodename, j.nodeport,
       j.database, j.username, j.active
FROM cron.job j
WHERE j.jobname = 'pln-provider-paid-carry-close-1m'
  AND NOT EXISTS (
    SELECT 1 FROM public.cron_job_backup_20261122 b
    WHERE b.jobname = j.jobname
  );

SELECT cron.unschedule('pln-provider-paid-carry-close-1m')
WHERE EXISTS (
  SELECT 1 FROM cron.job WHERE jobname = 'pln-provider-paid-carry-close-1m'
);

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

SELECT count(*) AS backup_rows
FROM public.cron_job_backup_20261122
WHERE jobname = 'pln-provider-paid-carry-close-1m';
