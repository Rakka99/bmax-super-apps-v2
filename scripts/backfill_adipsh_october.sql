-- Bounded backfill for 53511.adipsh October 202610 billings.
-- Runs on odd minutes so the fair rotation (even minutes) keeps working.
-- Self-terminates when every ACTIVE adipsh customer has a 202610 billing,
-- or at the hard stop below (prevents an open-ended provider load).
--
-- Unschedules itself; to stop early:
--   SELECT cron.unschedule('adipsh-oct-backfill');
--
-- Apply as supabase_admin (cron jobs are owned by supabase_admin):
--   docker exec -i supabase-db psql -U supabase_admin -d postgres < backfill_adipsh_october.sql

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'adipsh-oct-backfill') THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
  END IF;
END
$$;

SELECT cron.schedule(
  'adipsh-oct-backfill',
  '1-59/3 * * * *',
  $job$
  DO $bf$
  DECLARE
    remaining integer;
  BEGIN
    -- Hard stop: do not keep hitting the provider longer than needed.
    IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
      PERFORM cron.unschedule('adipsh-oct-backfill');
      RETURN;
    END IF;

    SELECT count(*) INTO remaining
    FROM public.customers c
    WHERE c.biller_id = '53511.adipsh'
      AND c.status = 'ACTIVE'
      AND NOT EXISTS (
        SELECT 1 FROM public.billings b
        WHERE b.customer_id = c.id AND b.period = '202610'
      );

    IF remaining = 0 THEN
      PERFORM cron.unschedule('adipsh-oct-backfill');
      RETURN;
    END IF;

    PERFORM net.http_post(
      url := 'http://api-gw:8000/functions/v1/pln-status-engine',
      headers := jsonb_build_object(
        'Content-Type', 'application/json',
        'x-engine-key', (SELECT decrypted_secret FROM vault.decrypted_secrets WHERE name = 'PITU_API_KEY' LIMIT 1)
      ),
      body := jsonb_build_object(
        'period', '202610',
        'max_records', 12,
        'biller_username', '53511.adipsh',
        'missing_only', true
      ),
      timeout_milliseconds := 120000
    );
  END
  $bf$;
  $job$
);

SELECT jobid, jobname, schedule, active
FROM cron.job
WHERE jobname = 'adipsh-oct-backfill';
