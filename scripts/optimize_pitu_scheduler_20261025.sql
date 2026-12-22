-- Optimasi scheduler inquiry PITU — 2026-10-25
-- Tujuan:
--   1. Hapus job 13 (retry 202609) yang 60 menit terakhir menghasilkan 0 kandidat / 0 update.
--   2. Job 14 (fair rotation) tetap tiap 2 menit pada menit GENAP.
--   3. Job 18 (backfill adipsh Oktober) pindah ke menit GANJIL + guard RUNNING,
--      sehingga tidak pernah ada dua invokasi edge function bersamaan.
--      Dua invokasi paralel punya pacing sendiri-sendiri dan memicu HTTP 429.
-- Rollback:
--   SELECT cron.schedule('adipsh-oct-backfill', '1-59/3 * * * *', <command lama tanpa guard>);
--   SELECT cron.schedule('pitu-september-retry', '1-59/10 * * * *', <command job 13>);
--   (lihat reports/audit-inquiry-ram-20261025.md untuk command lengkap)

SELECT cron.unschedule(13);

SELECT cron.alter_job(
  18,
  schedule := '1-59/2 * * * *',
  command := $bf$
DO $job$
DECLARE
  remaining integer;
BEGIN
  -- Hard stop: jangan menembak provider lebih lama dari yang diperlukan.
  IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  -- Satu job inquiry pada satu waktu. Invokasi paralel melewati pacing
  -- per-isolate dan menyebabkan HTTP 429 dari Pitu.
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
