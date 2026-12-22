-- Revert anchor cursor adipsh — 2026-10-25
-- Alasan: anchor memaksa setiap batch memindai range rendah yang sudah padat billing
-- (hanya 5-6 kandidat per 100), sementara 775 dari 1.066 sisa berada di atas 535110800000.
-- Tanpa anchor, cursor maju alami dan menyapu populasi padat ~13 kandidat/batch.
-- Guard serialisasi, jadwal ganjil, dan max_records tetap dipertahankan.

SELECT cron.alter_job(
  18,
  schedule := '1-59/2 * * * *',
  command := $bf$
DO $job$
DECLARE
  remaining integer;
BEGIN
  IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  IF EXISTS (
    SELECT 1 FROM public.sync_jobs
    WHERE job_type = 'PITU_PLN_STATUS' AND status = 'RUNNING'
  ) THEN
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
      'max_records', 25,
      'biller_username', '53511.adipsh',
      'missing_only', true
    ),
    timeout_milliseconds := 120000
  );
END
$job$;
$bf$
);
